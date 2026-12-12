package tvroute

import (
	"fmt"
	"path/filepath"
	"strings"
	"testing"
	"testing/synctest"
	"time"

	"github.com/legogit007/tv-router/golib/filter"
)

// labRouter's app is uid 10001. The "Trackers and ads" list holds
// ads.decision.example.

func withAdList(t *testing.T, r *Router) {
	t.Helper()
	p := filepath.Join(t.TempDir(), "ads.txt")
	writeFile(t, p, "decision.example\n")
	if err := r.LoadAdList(p); err != nil {
		t.Fatal(err)
	}
}

// sendA sends one A query and reports whether it was answered locally
// (blocked) instead of forwarded.
func sendA(t *testing.T, r *Router, tn *tunnel, h *hostCapture, sport uint16, name string) bool {
	t.Helper()
	before := pushed(tn)
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, DNSIPv4, sport, 53, dnsQuery(name, filter.TypeA)))
	local := len(h.take()) == 1
	fwd := pushed(tn) > before
	if local == fwd {
		t.Fatalf("%s: local=%v forwarded=%v", name, local, fwd)
	}
	drain(tn)
	return local
}

func TestLevelsTrackersIsDefault(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	withAdList(t, r)
	if !sendA(t, r, tn, h, 42000, "x.ads.example.com") {
		t.Fatal("tracker list must apply by default")
	}
	if sendA(t, r, tn, h, 42001, "ads.decision.example") {
		t.Fatal("ad-decision list must not apply at the default level")
	}
}

func TestLevelAdsBlocksAdDecision(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	withAdList(t, r)
	if err := r.SetAppLevels("10001=2"); err != nil {
		t.Fatal(err)
	}
	if !sendA(t, r, tn, h, 42010, "ads.decision.example") || !sendA(t, r, tn, h, 42011, "x.ads.example.com") {
		t.Fatal("Trackers and ads must block both lists")
	}
	// SNI too
	r.fromApps(tcpTo(t, "203.0.113.7", 42012, 443, 0x02, nil))
	r.fromApps(tcpTo(t, "203.0.113.7", 42012, 443, 0x18, clientHello(t, "pubads.decision.example")))
	lastRST(t, h.take())
	// The list survives a reload of the main lists.
	dir := t.TempDir()
	writeFile(t, filepath.Join(dir, "b.txt"), "other.example\n")
	if err := r.LoadBlocklists(filepath.Join(dir, "b.txt"), "", ""); err != nil {
		t.Fatal(err)
	}
	if !sendA(t, r, tn, h, 42013, "ads.decision.example") {
		t.Fatal("ads list lost after LoadBlocklists")
	}
	// Turning blocking off still turns everything off.
	r.SetBlocking(false)
	if sendA(t, r, tn, h, 42014, "ads.decision.example") {
		t.Fatal("blocking off must win over Trackers and ads")
	}
	r.SetBlocking(true)
	if !sendA(t, r, tn, h, 42015, "ads.decision.example") {
		t.Fatal("Trackers and ads lost after blocking off/on")
	}
}

func TestLevelOffFiltersNothing(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	if err := r.SetAppLevels("10001=0"); err != nil {
		t.Fatal(err)
	}
	if sendA(t, r, tn, h, 42020, "x.ads.example.com") {
		t.Fatal("level Off must not block")
	}
	// DoT is not refused either
	r.fromApps(tcpTo(t, "94.140.14.14", 42021, 853, 0x02, nil))
	if pushed(tn) != 1 {
		t.Fatal("level Off must not refuse DoT")
	}
	// The IPv6 rule is routing, not blocking: still applies (tested in
	// ipv6_test.go with blocking off).
}

// The fake clock of a synctest bubble runs the app's real 15-minute pause in
// no time, and checks the last millisecond of it.
func TestPauseExpires(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		r, tn, h := labRouter(t, fullConf)
		const pause = 15 * time.Minute
		until := time.Now().Add(pause).UnixMilli()
		if err := r.SetAppLevels(fmt.Sprintf("10001=1,%d", until)); err != nil {
			t.Fatal(err)
		}
		if sendA(t, r, tn, h, 42030, "x.ads.example.com") {
			t.Fatal("paused app must not be filtered")
		}
		time.Sleep(pause - time.Millisecond)
		if sendA(t, r, tn, h, 42031, "x.ads.example.com") {
			t.Fatal("filtered before the pause ended")
		}
		time.Sleep(time.Millisecond)
		if !sendA(t, r, tn, h, 42032, "x.ads.example.com") {
			t.Fatal("filtering must come back when the pause ends")
		}
	})
}

func TestOtherAppsKeepTheirLevel(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	if err := r.SetAppLevels("20002=0"); err != nil { // another app off
		t.Fatal(err)
	}
	if !sendA(t, r, tn, h, 42040, "x.ads.example.com") {
		t.Fatal("app 10001 must keep the default level")
	}
}

func TestSetAppLevelsRejectsBadLines(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	if err := r.SetAppLevels("10001=0"); err != nil {
		t.Fatal(err)
	}
	for _, bad := range []string{"x=1", "10001=3", "10001=-1", "-5=1", "10001", "10001=1,soon", "10001=1,-4"} {
		if err := r.SetAppLevels(bad); err == nil {
			t.Fatalf("%q accepted", bad)
		}
	}
	// the earlier map is still in force
	if sendA(t, r, tn, h, 42050, "x.ads.example.com") {
		t.Fatal("a rejected spec must not change the levels")
	}
	if err := r.SetAppLevels(""); err != nil {
		t.Fatal(err)
	}
	if !sendA(t, r, tn, h, 42051, "x.ads.example.com") {
		t.Fatal("empty spec must reset every app to the default")
	}
}

func TestBundledAdDecisionList(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	if err := r.LoadAdList("../../android/app/src/main/assets/blocklists/tv-ad-decision.txt"); err != nil {
		t.Fatal(err)
	}
	if err := r.SetAppLevels("10001=2"); err != nil {
		t.Fatal(err)
	}
	for i, name := range []string{"pubads.g.doubleclick.net.fwmrm.net", "imasdk.googleapis.com", "dai.google.com", "aax.amazon-adsystem.com"} {
		if !sendA(t, r, tn, h, uint16(42060+i), name) {
			t.Fatalf("%s not blocked by the bundled ad-decision list", name)
		}
	}
	// Video, login and DRM hosts seen on the TV stay open even at Trackers and ads.
	for i, name := range []string{"vod-origin-cdn.cms-api.tvnz.co.nz", "watch-cdn.edge-api.tvnz.co.nz", "rr1---sn-abc.googlevideo.com", "www.youtube.com", "accounts.google.com"} {
		if sendA(t, r, tn, h, uint16(42070+i), name) {
			t.Fatalf("%s blocked at Trackers and ads", name)
		}
	}
}

func TestStatusReportsTunnelIPv6(t *testing.T) {
	r, tn, _ := labRouter(t, "off")
	var s Status
	jsonInto(t, r.StatusJSON(), &s)
	if len(s.Tunnels) != 1 || s.Tunnels[0].IPv6 {
		t.Fatalf("want one tunnel without IPv6: %+v", s.Tunnels)
	}
	tn.addr6 = netip6("2001:db8:1::2")
	jsonInto(t, r.StatusJSON(), &s)
	if !s.Tunnels[0].IPv6 || !strings.Contains(r.StatusJSON(), `"ipv6":true`) {
		t.Fatal("ipv6 flag not reported")
	}
}
