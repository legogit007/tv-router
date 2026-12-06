package tvroute

import (
	"encoding/json"
	"fmt"
	"path/filepath"
	"strings"
	"testing"

	"github.com/legogit007/tv-router/golib/filter"
)

func candRouter(t *testing.T) (*Router, *int64) {
	t.Helper()
	r, _, _ := labRouter(t, fullConf)
	clock := int64(1_000_000)
	r.ab.cands.now = func() int64 { return clock }
	r.SetCandidates(true)
	return r, &clock
}

func lookup(t *testing.T, r *Router, sport uint16, name string, typ uint16) {
	t.Helper()
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, DNSIPv4, sport, 53, dnsQuery(name, typ)))
}

func cands(t *testing.T, r *Router) candidateList {
	t.Helper()
	var c candidateList
	if err := json.Unmarshal([]byte(r.CandidatesJSON()), &c); err != nil {
		t.Fatal(err)
	}
	return c
}

func find(c candidateList, host string) *candidate {
	for i := range c.Hosts {
		if c.Hosts[i].Host == host {
			return &c.Hosts[i]
		}
	}
	return nil
}

func TestCandidatesOffByDefault(t *testing.T) {
	r, _, _ := labRouter(t, fullConf)
	lookup(t, r, 40000, "new.example.net", filter.TypeA)
	if c := cands(t, r); c.On || len(c.Hosts) != 0 {
		t.Fatalf("finder recorded while off: %+v", c)
	}
}

func TestCandidatesOnlyUnknownNames(t *testing.T) {
	r, _ := candRouter(t)
	dir := t.TempDir()
	writeFile(t, filepath.Join(dir, "ads.txt"), "ads-decision.example\n")
	if err := r.LoadAdList(filepath.Join(dir, "ads.txt")); err != nil {
		t.Fatal(err)
	}
	lookup(t, r, 40000, "New.Example.NET", filter.TypeA)    // unknown: kept, lower-cased
	lookup(t, r, 40001, "x.ads.example.com", filter.TypeA)  // blocked
	lookup(t, r, 40002, "ok.ads.example.com", filter.TypeA) // allowlisted
	lookup(t, r, 40003, "dns.example", filter.TypeA)        // encrypted-DNS list
	lookup(t, r, 40004, "ads-decision.example", filter.TypeA)
	lookup(t, r, 40005, "_dns.resolver.arpa", filter.TypeSVCB)
	lookup(t, r, 40006, "4.3.2.1.in-addr.arpa", 12)
	lookup(t, r, 40007, "printer.local", filter.TypeA)
	lookup(t, r, 40008, "video.example.org", filter.TypeHTTPS) // stripped, still a sighting
	lookup(t, r, 40009, "txt.example.org", 16)                 // TXT: not a host lookup
	c := cands(t, r)
	if len(c.Hosts) != 2 || find(c, "new.example.net") == nil || find(c, "video.example.org") == nil {
		t.Fatalf("%+v", c.Hosts)
	}
	if e := find(c, "new.example.net"); !e.DNS || e.TLS || e.UID != 10001 || e.Hits != 1 || e.Outside != 1 {
		t.Fatalf("%+v", e)
	}
}

func TestCandidatesNotForUnfilteredApps(t *testing.T) {
	r, clock := candRouter(t)
	if err := r.SetAppLevels("10001=0"); err != nil {
		t.Fatal(err)
	}
	lookup(t, r, 40000, "a.example.net", filter.TypeA)
	if err := r.SetAppLevels(fmt.Sprintf("10001=1,%d", *clock+60_000)); err != nil { // paused
		t.Fatal(err)
	}
	r.SetBlocking(false)
	lookup(t, r, 40001, "b.example.net", filter.TypeA)
	if c := cands(t, r); len(c.Hosts) != 0 {
		t.Fatalf("%+v", c.Hosts)
	}
}

func TestCandidatesTLSWithoutDNS(t *testing.T) {
	r, _ := candRouter(t)
	r.fromApps(tcpSeg(t, 41000, 443, tcpSYN, nil))
	r.fromApps(tcpSeg(t, 41000, 443, 0x18, clientHello(t, "events.statsigapi.net")))
	c := cands(t, r)
	e := find(c, "events.statsigapi.net")
	if e == nil || !e.TLS || e.DNS || e.Score != 3 || strings.Join(e.Why, ",") != "name,no-dns" {
		t.Fatalf("%+v", c.Hosts)
	}
	// A blocked SNI is not a candidate.
	r.fromApps(tcpSeg(t, 41001, 443, tcpSYN, nil))
	r.fromApps(tcpSeg(t, 41001, 443, 0x18, clientHello(t, "tracker.example")))
	if len(cands(t, r).Hosts) != 1 {
		t.Fatal("blocked SNI recorded")
	}
}

func TestCandidatesAdBreaks(t *testing.T) {
	r, clock := candRouter(t)
	lookup(t, r, 40000, "content.example.net", filter.TypeA) // normal playback
	*clock += 60_000
	lookup(t, r, 40001, "pre.example.net", filter.TypeA) // just before the ad
	*clock += 3_000
	r.SetAdSignal(10001, 15_000)
	*clock += 2_000
	lookup(t, r, 40002, "during.example.net", filter.TypeA)
	lookup(t, r, 40003, "during.example.net", filter.TypeA) // same break counts once
	r.SetAdSignal(10001, 15_000)                            // repeated metadata: same break
	*clock += 60_000
	lookup(t, r, 40004, "content.example.net", filter.TypeA)
	*clock += 60_000
	r.SetAdSignal(10001, 15_000) // second break
	*clock += 1_000
	lookup(t, r, 40005, "during.example.net", filter.TypeA)

	c := cands(t, r)
	if c.Hosts[0].Host != "during.example.net" {
		t.Fatalf("order %+v", c.Hosts)
	}
	d, p, n := find(c, "during.example.net"), find(c, "pre.example.net"), find(c, "content.example.net")
	if d.AdBreaks != 2 || d.Outside != 0 || d.Score != 4 || d.Why[0] != "only-near-ads" {
		t.Fatalf("during %+v", d)
	}
	if p.AdBreaks != 1 || p.Outside != 0 || p.Score != 3 {
		t.Fatalf("pre %+v", p)
	}
	if n.AdBreaks != 0 || n.Outside != 2 || n.Score != 0 {
		t.Fatalf("content %+v", n)
	}
}

func TestCandidatesCapAndClear(t *testing.T) {
	r, _ := candRouter(t)
	for i := range maxCands + 10 {
		lookup(t, r, uint16(20000+i%40000), fmt.Sprintf("h%d.example.net", i), filter.TypeA)
	}
	c := cands(t, r)
	if len(c.Hosts) != maxCands || c.Dropped != 10 {
		t.Fatalf("%d kept, %d dropped", len(c.Hosts), c.Dropped)
	}
	r.SetCandidates(false)
	if c := cands(t, r); c.On || len(c.Hosts) != 0 || c.Dropped != 0 {
		t.Fatal("off did not clear")
	}
	r.SetAdSignal(10001, 1000) // ignored while off
	if len(r.ab.cands.ad) != 0 {
		t.Fatal("ad signal kept while off")
	}
}

func TestCandidatesJSONHasNoTimes(t *testing.T) {
	r, _ := candRouter(t)
	lookup(t, r, 40000, "a.example.net", filter.TypeA)
	s := r.CandidatesJSON()
	for _, bad := range []string{"lastMs", "1000000", "Ms\""} {
		if strings.Contains(s, bad) {
			t.Fatalf("time in export: %s", s)
		}
	}
}

func TestNameWords(t *testing.T) {
	for host, want := range map[string]bool{
		"events.statsigapi.net":   true,
		"log2.example.com":        true,
		"tv-metrics.example.co":   true,
		"ads_v2.example.com":      true,
		"adobe.com":               false,
		"download.example.com":    false,
		"example.ad":              false,
		"loading.example.com":     false,
		"vod-origin-cdn.example":  false,
		"firebaselogging-pa.goog": false,
	} {
		if nameWords(host) != want {
			t.Errorf("%s: want %v", host, want)
		}
	}
}

func TestCandName(t *testing.T) {
	for in, want := range map[string]string{
		"A.B.":                     "a.b",
		"nodot":                    "",
		"x.home.arpa":              "",
		"bad name.example":         "",
		strings.Repeat("a.", 130):  "",
		"_dmarc.example.com":       "_dmarc.example.com",
		"xn--bcher-kva.example.de": "xn--bcher-kva.example.de",
	} {
		if got := candName(in); got != want {
			t.Errorf("%q: got %q want %q", in, got, want)
		}
	}
}
