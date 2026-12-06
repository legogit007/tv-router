package tvroute

// Regression tests for ways around the ad blocker. Each one worked
// against an earlier version of the filter.

import (
	"encoding/binary"
	"net/netip"
	"os"
	"testing"

	"github.com/legogit007/tv-router/golib/filter"
)

func lastRST(t *testing.T, got [][]byte) pkt {
	t.Helper()
	if len(got) == 0 {
		t.Fatal("nothing written to the app")
	}
	p, ok := parse(got[len(got)-1])
	if !ok || p.proto != protoTCP || p.b[p.l4+13]&tcpRST == 0 {
		t.Fatal("last packet to the app is not a RST")
	}
	if binary.BigEndian.Uint16(p.b[p.l4+16:]) != l4Checksum(p) {
		t.Fatal("RST has a bad checksum")
	}
	return p
}

// Plain DNS to a hard-coded resolver is filtered like DNS to the VPN.
func TestHardcodedResolverFiltered(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "8.8.8.8", 50000, 53, dnsQuery("x.ads.example.com", filter.TypeA)))
	if pushed(tn) != 0 {
		t.Fatal("blocked name sent to 8.8.8.8 reached the tunnel")
	}
	got := h.take()
	if len(got) != 1 {
		t.Fatal("no local answer")
	}
	p, _ := parse(got[0])
	if p.src.String() != "8.8.8.8" || p.sport != 53 || p.dport != 50000 {
		t.Fatalf("answer must come from the resolver the app asked: %v:%d", p.src, p.sport)
	}
	// an unlisted name goes to 8.8.8.8 itself (not redirected) ...
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "8.8.8.8", 50001, 53, dnsQuery("metrics.shop.example", filter.TypeA)))
	out := drain(tn)
	if len(out) != 1 {
		t.Fatal("unlisted query not forwarded")
	}
	if q, _ := parse(out[0]); q.dst.String() != "8.8.8.8" {
		t.Fatalf("query redirected to %v", q.dst)
	}
	// ... and its answer is uncloaked
	r.fromTunnel(tn, buildPacket(t, false, protoUDP, "8.8.8.8", "10.2.0.2", 53, 50001, dnsAnswerCNAME("metrics.shop.example", "x.tracker.example")))
	got = h.take()
	if len(got) != 1 {
		t.Fatal("answer not delivered")
	}
	p, _ = parse(got[0])
	resp, _ := filter.ParseResponse(got[0][p.l4+8:])
	if len(resp.CNAMEs) != 0 || len(resp.Addrs) != 1 || !resp.Addrs[0].IsUnspecified() || p.src.String() != "8.8.8.8" {
		t.Fatalf("CNAME-cloaked tracker from 8.8.8.8 not blocked: %+v", resp)
	}
	// HTTPS records are stripped there too
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "8.8.8.8", 50002, 53, dnsQuery("video.example.com", filter.TypeHTTPS)))
	if pushed(tn) != 0 || len(h.take()) != 1 {
		t.Fatal("HTTPS query to 8.8.8.8 not stripped")
	}
}

// Plain DNS to a hard-coded resolver, over IPv6.
func TestHardcodedResolverIPv6(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	tn.addr6 = netip6("2001:db8:1::2")
	r.fromApps(buildPacket(t, true, protoUDP, HostIPv6, "2001:4860:4860::8888", 50010, 53, dnsQuery("x.ads.example.com", filter.TypeAAAA)))
	if pushed(tn) != 0 {
		t.Fatal("IPv6 query reached the tunnel")
	}
	got := h.take()
	if len(got) != 1 {
		t.Fatal("no local IPv6 answer")
	}
	p, _ := parse(got[0])
	if !p.v6 || p.src.String() != "2001:4860:4860::8888" || binary.BigEndian.Uint16(got[0][p.l4+6:]) != l4Checksum(p) {
		t.Fatal("bad IPv6 answer")
	}
}

// DNS over TCP, query direction.
func TestDNSOverTCPQueryRefused(t *testing.T) {
	for _, dst := range []string{DNSIPv4, "8.8.8.8"} {
		r, tn, h := labRouter(t, fullConf)
		q := dnsQuery("x.ads.example.com", filter.TypeA)
		msg := append([]byte{byte(len(q) >> 8), byte(len(q))}, q...)
		r.fromApps(tcpTo(t, dst, 50020, 53, 0x02, nil))
		// split the framed query over two segments: blocked when complete
		r.fromApps(tcpTo(t, dst, 50020, 53, 0x18, msg[:5]))
		if pushed(tn) != 2 || len(h.take()) != 0 {
			t.Fatalf("%s: incomplete query should pass", dst)
		}
		r.fromApps(tcpTo(t, dst, 50020, 53, 0x18, msg[5:]))
		if pushed(tn) != 2 {
			t.Fatalf("%s: completing segment of a blocked query reached the tunnel", dst)
		}
		if p := lastRST(t, h.take()); p.src.String() != dst {
			t.Fatalf("RST from %v", p.src)
		}
	}
}

// DNS over TCP, answer direction (CNAME uncloaking).
func TestDNSOverTCPAnswerCNAME(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	q := dnsQuery("metrics.shop.example", filter.TypeA)
	r.fromApps(tcpTo(t, "8.8.8.8", 50030, 53, 0x02, nil))
	r.fromApps(tcpTo(t, "8.8.8.8", 50030, 53, 0x18, append([]byte{0, byte(len(q))}, q...)))
	if pushed(tn) != 2 {
		t.Fatal("unlisted TCP query blocked")
	}
	srv := func(flags byte, seq uint32, data []byte) []byte {
		b := buildPacket(t, false, protoTCP, "8.8.8.8", "10.2.0.2", 53, 50030, data)
		b[20+13] = flags
		binary.BigEndian.PutUint32(b[20+4:], seq)
		return b
	}
	r.fromTunnel(tn, srv(0x12, 5000, nil)) // SYN-ACK
	a := dnsAnswerCNAME("metrics.shop.example", "x.tracker.example")
	framed := append([]byte{byte(len(a) >> 8), byte(len(a))}, a...)
	r.fromTunnel(tn, srv(0x18, 5001, framed[:10]))
	r.fromTunnel(tn, srv(0x18, 5001, framed[:10])) // retransmission
	if n := len(h.take()); n != 3 {
		t.Fatalf("SYN-ACK and partial answers should pass, got %d", n)
	}
	r.fromTunnel(tn, srv(0x18, 5011, framed[10:]))
	got := h.take()
	if len(got) != 1 {
		t.Fatalf("want only a RST, got %d packets", len(got))
	}
	p := lastRST(t, got)
	if p.src.String() != "8.8.8.8" || p.dst.String() != HostIPv4 || binary.BigEndian.Uint32(p.b[p.l4+4:]) != 5011 {
		t.Fatalf("RST must be from the resolver at the app's next expected byte, got seq %d", binary.BigEndian.Uint32(p.b[p.l4+4:]))
	}
	// an unlisted answer passes whole
	r2, tn2, h2 := labRouter(t, fullConf)
	r2.fromApps(tcpTo(t, "9.9.9.9", 50031, 53, 0x02, nil))
	b := buildPacket(t, false, protoTCP, "9.9.9.9", "10.2.0.2", 53, 50031, append([]byte{0, byte(len(q))}, q...))
	b[20+13] = 0x18
	r2.fromTunnel(tn2, b)
	if len(h2.take()) != 1 {
		t.Fatal("clean TCP answer not delivered")
	}
}

// DNS over QUIC.
func TestDoQRefused(t *testing.T) {
	r, tn, _ := labRouter(t, fullConf)
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "203.0.113.200", 50040, 853, make([]byte, 1200)))
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "203.0.113.200", 50040, 853, make([]byte, 1200)))
	if pushed(tn) != 0 {
		t.Fatal("UDP 853 forwarded")
	}
}

// DoH to a bundled encrypted-DNS address, with or without SNI.
func TestDoHByAddressRefused(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	r.fromApps(tcpTo(t, "198.51.100.53", 50050, 443, 0x02, nil))
	if pushed(tn) != 0 {
		t.Fatal("TCP 443 to a DoH address forwarded")
	}
	lastRST(t, h.take())
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "198.51.100.53", 50051, 443, make([]byte, 1200)))
	if pushed(tn) != 0 {
		t.Fatal("QUIC to a DoH address forwarded")
	}
	tn.addr6 = netip6("2001:db8:1::2")
	r.fromApps(buildPacket(t, true, protoUDP, HostIPv6, "2001:db8::53", 50052, 443, make([]byte, 1200)))
	if pushed(tn) != 0 {
		t.Fatal("IPv6 DoH address forwarded")
	}
	// plain DNS to the same address stays open (it is filtered instead)
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "198.51.100.53", 50053, 53, dnsQuery("video.example.com", filter.TypeA)))
	if pushed(tn) != 1 {
		t.Fatal("port 53 to a DoH address must stay open")
	}
	var s BlockStatus
	jsonInto(t, r.BlockStatusJSON(), &s)
	if s.Apps[0].Bypass != 3 {
		t.Fatalf("bypass count %d", s.Apps[0].Bypass)
	}
}

// A ClientHello in many tiny segments.
func TestTinySegments(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	ch := clientHello(t, "pixel.tracker.example")
	r.fromApps(tcpTo(t, "203.0.113.7", 50060, 443, 0x02, nil))
	for i := 0; i < len(ch); i += 8 {
		r.fromApps(tcpTo(t, "203.0.113.7", 50060, 443, 0x18, ch[i:min(i+8, len(ch))]))
	}
	// Blocked as soon as the name is readable: the server never gets a
	// whole ClientHello.
	if n := pushed(tn); n >= 1+(len(ch)+7)/8 {
		t.Fatalf("every segment reached the tunnel (pushed %d)", n)
	}
	lastRST(t, h.take())
}

// A retransmitted first segment, and an out-of-order one.
func TestRetransmitAndReorder(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	ch := clientHello(t, "pixel.tracker.example")
	d := "203.0.113.7"
	r.fromApps(tcpAt(t, d, 50070, 443, 0x02, 999, nil))
	r.fromApps(tcpAt(t, d, 50070, 443, 0x18, 1000, ch[:60]))
	r.fromApps(tcpAt(t, d, 50070, 443, 0x18, 1000, ch[:60]))   // resend
	r.fromApps(tcpAt(t, d, 50070, 443, 0x18, 1030, ch[30:90])) // partial overlap
	if len(h.take()) != 0 {
		t.Fatal("blocked too early")
	}
	r.fromApps(tcpAt(t, d, 50070, 443, 0x18, 1000+200, ch[200:])) // gap: held back
	if pushed(tn) != 4 || len(h.take()) != 0 {
		t.Fatalf("out-of-order segment should be held (pushed %d)", pushed(tn))
	}
	r.fromApps(tcpAt(t, d, 50070, 443, 0x18, 1090, ch[90:])) // app resends in order
	if pushed(tn) != 4 {
		t.Fatalf("segment carrying the blocked name reached the tunnel (pushed %d)", pushed(tn))
	}
	lastRST(t, h.take())
}

// Ordinary traffic is untouched by the new reassembly.
func TestAllowedFlowsUntouched(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	ch := clientHello(t, "video.example.com")
	r.fromApps(tcpTo(t, "203.0.113.7", 50080, 443, 0x02, nil))
	for i := 0; i < len(ch); i += 100 {
		r.fromApps(tcpTo(t, "203.0.113.7", 50080, 443, 0x18, ch[i:min(i+100, len(ch))]))
	}
	r.fromApps(tcpTo(t, "203.0.113.7", 50080, 443, 0x18, []byte("GET / after hello")))
	r.fromApps(tcpTo(t, "203.0.113.7", 50081, 80, 0x02, nil))
	r.fromApps(tcpTo(t, "203.0.113.7", 50081, 80, 0x18, []byte("GET / HTTP/1.1\r\n\r\n")))
	want := 1 + (len(ch)+99)/100 + 1 + 2
	if pushed(tn) != want || len(h.take()) != 0 {
		t.Fatalf("pushed %d want %d", pushed(tn), want)
	}
	// filter off: hard-coded DNS and 853 go through untouched
	r.SetBlocking(false)
	drain(tn)
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "8.8.8.8", 50082, 53, dnsQuery("x.ads.example.com", filter.TypeA)))
	r.fromApps(buildPacket(t, false, protoUDP, HostIPv4, "203.0.113.200", 50083, 853, []byte("x")))
	if pushed(tn) != 2 || len(h.take()) != 0 {
		t.Fatal("blocking off must change nothing")
	}
}

// FuzzTCPStreams drives the sequence-number reassembly (TLS and DNS over
// TCP, both directions) with arbitrary segment cuts, sequence numbers and
// payloads. ctl picks, per segment: direction, port, cut length, seq jitter.
func FuzzTCPStreams(f *testing.F) {
	f.Add([]byte{0, 5, 1, 0, 2, 3}, []byte{0x16, 3, 1, 0, 40, 1, 0, 0, 36, 3, 3})
	f.Add([]byte{1, 2, 0, 9, 0, 1}, []byte{0, 12, 0xab, 0xcd, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0})
	f.Fuzz(func(t *testing.T, ctl, data []byte) {
		r, tn, _ := labRouter(t, fullConf)
		mk := func(fromSrv bool, dport uint16, flags byte, seq uint32, d []byte) []byte {
			var b []byte
			if fromSrv {
				b = buildPacket(t, false, protoTCP, "203.0.113.7", "10.2.0.2", dport, 50100, d)
			} else {
				b = buildPacket(t, false, protoTCP, HostIPv4, "203.0.113.7", 50100, dport, d)
			}
			b[20+13] = flags
			binary.BigEndian.PutUint32(b[20+4:], seq)
			return b
		}
		port := uint16(443)
		if len(ctl) > 0 && ctl[0]&1 == 1 {
			port = 53
		}
		r.fromApps(mk(false, port, 0x02, 999, nil))
		r.fromTunnel(tn, mk(true, port, 0x12, 4999, nil))
		var up, down uint32 = 1000, 5000
		off := 0
		for i := 1; i+2 < len(ctl) && off < len(data); i += 3 {
			n := int(ctl[i+1])%64 + 1
			e := min(off+n, len(data))
			jit := uint32(int8(ctl[i+2]))
			if ctl[i]&1 == 0 {
				r.fromApps(mk(false, port, ctl[i]&0x1f|0x10, up+jit, data[off:e]))
				up += uint32(e - off)
			} else {
				r.fromTunnel(tn, mk(true, port, ctl[i]&0x1f|0x10, down+jit, data[off:e]))
				down += uint32(e - off)
			}
			off = e
		}
		drain(tn)
	})
}

// TestBundledLists loads the files the APK ships, the way Blocking.kt does.
func TestBundledLists(t *testing.T) {
	d := "../../android/app/src/main/assets/blocklists/"
	if _, err := os.Stat(d + "hagezi-pro.txt"); err != nil {
		t.Skip("assets not found")
	}
	r := NewRouter(nil, &countingOwner{uid: 1})
	if err := r.LoadBlocklists(d+"hagezi-pro.txt,"+d+"tv-extras.txt", "", d+"hagezi-doh.txt,"+d+"hagezi-doh-ips.txt,"+d+"tv-doh-ips.txt"); err != nil {
		t.Fatal(err)
	}
	c := r.ab.cfg.Load()
	t.Logf("block %d, doh names %d, doh addresses %d, %d ms", c.block.Len(), c.doh.Len(), len(c.dohIPs), r.ab.loadMs.Load())
	if c.block.Len() < 250000 || c.doh.Len() < 3000 || len(c.dohIPs) < 1400 {
		t.Fatal("lists smaller than expected")
	}
	for _, ip := range []string{"1.1.1.1", "8.8.8.8", "9.9.9.9", "94.140.14.14", "208.67.222.222", "2606:4700:4700::1111", "2001:4860:4860::8888"} {
		if !r.ab.isDoHAddr(c, netip.MustParseAddr(ip)) {
			t.Fatalf("%s not listed", ip)
		}
	}
	for _, n := range []string{"cloudflare-dns.com", "dns.google", "lma.npaw.com", "pubads.g.doubleclick.net",
		"cdn.segment.io", "firebaseinappmessaging.googleapis.com", "featureassets.org", "x.doubleverify.com", "control.kochava.com"} {
		if !c.match(n) {
			t.Fatalf("%s not blocked", n)
		}
	}
	for _, n := range []string{"www.youtube.com", "vod-origin-cdn.cms-api.tvnz.co.nz", "rr1---sn-abc.googlevideo.com",
		"youtubei.googleapis.com", "watch-cdn.edge-api.tvnz.co.nz", "go-widevine-proxy-cdn.edge-api.tvnz.co.nz",
		"rest-prod-tvnz.evergentpd.com", "firebaseremoteconfig.googleapis.com", "i.ytimg.com"} {
		if c.match(n) {
			t.Fatalf("content host %s blocked", n)
		}
	}
}
