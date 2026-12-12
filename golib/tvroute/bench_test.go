package tvroute

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/legogit007/tv-router/golib/filter"
)

// Benchmarks of the work done per packet and per connection. Run with
//
//	go test -run='^$' -bench=. -benchmem -count=10 ./tvroute
//
// and compare runs with benchstat.

// benchRouter is a router with one fake tunnel for app 10001, writing to a
// discarding TUN, with a block list the size of a real one (250k names).
func benchRouter(b *testing.B) (*Router, *tunnel) {
	b.Helper()
	r := NewRouter(nil, &countingOwner{uid: 10001})
	tn := fakeTunnel(r, "UK")
	tn.dns4 = netip4("10.2.0.1")
	if err := r.SetUidMap("10001=UK"); err != nil {
		b.Fatal(err)
	}
	r.host = discardHost{}
	var sb strings.Builder
	for i := range 250_000 {
		fmt.Fprintf(&sb, "host%06x.example.com\n", i)
	}
	sb.WriteString("ads.example.com\n")
	path := filepath.Join(b.TempDir(), "block.txt")
	if err := os.WriteFile(path, []byte(sb.String()), 0o600); err != nil {
		b.Fatal(err)
	}
	if err := r.LoadBlocklists(path, "", ""); err != nil {
		b.Fatal(err)
	}
	return r, tn
}

// An app packet on an existing flow, routed into its tunnel and read by
// WireGuard: the path every packet an app sends takes.
func BenchmarkRouteKnownFlow(b *testing.B) {
	r, tn := benchRouter(b)
	pkt := udpFromApp(b, 40000)
	bufs, sizes := [][]byte{make([]byte, 1500)}, []int{0}
	r.fromApps(pkt)
	drain(tn)
	b.SetBytes(int64(len(pkt)))
	for b.Loop() {
		r.fromApps(pkt)
		if n, err := tn.pipe.Read(bufs, sizes, 0); n != 1 || err != nil {
			b.Fatalf("read %d, %v", n, err)
		}
	}
}

// A packet from the tunnel delivered to the app that owns the flow: the
// busiest direction while streaming.
func BenchmarkDeliverToApp(b *testing.B) {
	r, tn := benchRouter(b)
	r.fromApps(udpFromApp(b, 40000))
	drain(tn)
	reply := buildPacket(b, false, protoUDP, "203.0.113.9", "10.2.0.2", 443, 40000, make([]byte, 1200))
	in := make([]byte, len(reply))
	b.SetBytes(int64(len(reply)))
	for b.Loop() {
		copy(in, reply) // fromTunnel rewrites the addresses in place
		r.fromTunnel(tn, in)
	}
	if tn.inOK.Load() == 0 {
		b.Fatal("nothing delivered")
	}
}

// A lookup of a listed name, answered by the router itself. After each local
// answer the next query's owner is looked up again; on a TV that is a binder
// call, which the fake owner here doesn't cost, so this is the router's part
// only.
func BenchmarkDNSQueryBlocked(b *testing.B) {
	r, _ := benchRouter(b)
	q := buildPacket(b, false, protoUDP, HostIPv4, DNSIPv4, 40000, 53, dnsQuery("x.ads.example.com", filter.TypeA))
	for b.Loop() {
		r.fromApps(q)
	}
	if r.dnsLocal.Load() == 0 {
		b.Fatal("never answered locally")
	}
}

// A lookup of an unlisted name, checked and sent on to the tunnel's resolver.
func BenchmarkDNSQueryAllowed(b *testing.B) {
	r, tn := benchRouter(b)
	q := buildPacket(b, false, protoUDP, HostIPv4, DNSIPv4, 40000, 53, dnsQuery("www.example.org", filter.TypeA))
	bufs, sizes := [][]byte{make([]byte, 1500)}, []int{0}
	for b.Loop() {
		r.fromApps(q)
		if n, err := tn.pipe.Read(bufs, sizes, 0); n != 1 || err != nil {
			b.Fatalf("read %d, %v", n, err)
		}
	}
}

// The decision on a new TLS connection: read the ClientHello, match its
// name against the lists. Runs once per connection an app opens.
func BenchmarkTLSConnectionDecision(b *testing.B) {
	r, _ := benchRouter(b)
	seg := buildPacket(b, false, protoTCP, HostIPv4, "203.0.113.7", 40000, 443, clientHello(b, "rr3---sn-abc.googlevideo.com"))
	p, _ := parse(seg)
	p.b[p.l4+13] = 0x18 // PSH, ACK
	for b.Loop() {
		f := &flow{uid: 10001, ab: &abFlow{pending: true}}
		if fwd, _ := r.ab.onPacket(p, f); !fwd {
			b.Fatal("unlisted name refused")
		}
	}
}

// Reading the IP and transport headers of one packet.
func BenchmarkParsePacket(b *testing.B) {
	pkt := udpFromApp(b, 40000)
	for b.Loop() {
		if _, ok := parse(pkt); !ok {
			b.Fatal("not parsed")
		}
	}
}
