package tvroute

import (
	"encoding/json"
	"fmt"
	"testing"

	"github.com/legogit007/tv-router/golib/filter"
)

func recentOf(t *testing.T, r *Router, uid int64) []BlockedName {
	t.Helper()
	var got []BlockedName
	if err := json.Unmarshal([]byte(r.RecentBlockedJSON(uid)), &got); err != nil {
		t.Fatal(err)
	}
	return got
}

func query(t *testing.T, r *Router, port uint16, name string) {
	t.Helper()
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, DNSIPv4, port, 53, dnsQuery(name, filter.TypeA)))
}

func TestRecentBlockedNamesPerApp(t *testing.T) {
	r, _, _ := labRouter(t, fullConf)
	query(t, r, 41000, "x.ads.example.com")
	query(t, r, 41001, "tracker.example")
	query(t, r, 41002, "x.ads.example.com")
	query(t, r, 41003, "video.example.com")  // not blocked
	query(t, r, 41004, "ok.ads.example.com") // allowed by the bundled test allow list
	got := recentOf(t, r, 10001)
	want := []BlockedName{{"x.ads.example.com", 2}, {"tracker.example", 1}}
	if fmt.Sprint(got) != fmt.Sprint(want) {
		t.Fatalf("got %v, want %v (first-sighting order, counted)", got, want)
	}
	if n := len(recentOf(t, r, 10002)); n != 0 {
		t.Fatalf("another app has %d names", n)
	}
}

func TestRecentBlockedSkipsEncryptedDNS(t *testing.T) {
	r, _, _ := labRouter(t, fullConf)
	query(t, r, 41010, "dns.example")
	if got := recentOf(t, r, 10001); len(got) != 0 {
		t.Fatalf("encrypted-DNS name offered for allowing: %v", got)
	}
}

func TestRecentBlockedClearedWhenBlockingOff(t *testing.T) {
	r, _, _ := labRouter(t, fullConf)
	query(t, r, 41020, "tracker.example")
	r.SetBlocking(false)
	if got := recentOf(t, r, 10001); len(got) != 0 {
		t.Fatalf("names kept after blocking off: %v", got)
	}
}

func TestRecentBlockedCapEvictsLeastRecentlySeen(t *testing.T) {
	tb := newRecentBlocked()
	for i := range maxBlockedPerApp {
		tb.add(1, fmt.Sprintf("n%d.example", i))
	}
	tb.add(1, "n0.example") // n0 seen again: n1 is now the least recently seen
	tb.add(1, "new.example")
	got := tb.list(1)
	if len(got) != maxBlockedPerApp {
		t.Fatalf("%d entries", len(got))
	}
	for _, e := range got {
		if e.Name == "n1.example" {
			t.Fatal("least recently seen name kept")
		}
	}
	if got[0].Name != "n0.example" || got[0].Count != 2 || got[len(got)-1].Name != "new.example" {
		t.Fatalf("order or counts wrong: first %v last %v", got[0], got[len(got)-1])
	}
	for u := 2; u <= maxBlockedApps+5; u++ {
		tb.add(u, "a.example")
	}
	if len(tb.m) != maxBlockedApps {
		t.Fatalf("%d apps kept, cap %d", len(tb.m), maxBlockedApps)
	}
}

func TestSetAllowListAppliesWithoutReload(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	before := r.ab.cfg.Load().block
	if err := r.SetAllowList("tracker.example\nnot a domain\n"); err != nil {
		t.Fatal(err)
	}
	if r.ab.cfg.Load().block != before {
		t.Fatal("block list was reloaded")
	}
	query(t, r, 41030, "tracker.example")
	query(t, r, 41031, "sub.tracker.example")
	if pushed(tn) != 2 || len(h.take()) != 0 {
		t.Fatal("allowed name (or its subdomain) still blocked")
	}
	// The old allow entry is gone: the list is replaced, not added to.
	query(t, r, 41032, "ok.ads.example.com")
	if len(h.take()) != 1 {
		t.Fatal("replaced allow list still allows its old entry")
	}
	if err := r.SetAllowList(""); err != nil {
		t.Fatal(err)
	}
	drain(tn)
	query(t, r, 41033, "tracker.example")
	if pushed(tn) != 0 {
		t.Fatal("empty allow list still allows")
	}
}

func TestAllowNeverOpensEncryptedDNS(t *testing.T) {
	r, tn, _ := labRouter(t, fullConf)
	if err := r.SetAllowList("dns.example\n"); err != nil {
		t.Fatal(err)
	}
	c := r.ab.cfg.Load()
	if !c.match("dns.example") {
		t.Fatal("allow list opened an encrypted-DNS server")
	}
	if !c.dohOnly("dns.example") {
		t.Fatal("encrypted-DNS name no longer learned")
	}
	query(t, r, 41040, "dns.example")
	// Answered locally; forwarded only so its addresses are learned (never delivered).
	if pushed(tn) > 1 {
		t.Fatal("unexpected forwarding")
	}
}
