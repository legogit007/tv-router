package filter

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"crypto/tls"
	"encoding/binary"
	"encoding/hex"
	"maps"
	"net"
	"strings"
	"testing"
	"time"
)

func TestListMatch(t *testing.T) {
	l, kept, skipped, err := ParseList("# c\n! c\nads.example.com\n0.0.0.0 track.example.org\n||metrics.example.net^\n||x.com^$third-party\n*.wild.example\nlocalhost\nbad name\n")
	if err != nil {
		t.Fatal(err)
	}
	if kept != 4 || skipped != 3 { // modifier rule, localhost, "bad name"
		t.Fatalf("kept %d skipped %d", kept, skipped)
	}
	for name, want := range map[string]bool{
		"ads.example.com": true, "a.b.ads.example.com": true, "example.com": false,
		"xads.example.com": false, "track.example.org": true, "metrics.example.net": true,
		"cdn.metrics.example.net": true, "x.com": false, "wild.example": true, "a.wild.example": true,
	} {
		if _, got := l.Match(name); got != want {
			t.Errorf("%s: got %v want %v", name, got, want)
		}
	}
}

func TestNormalize(t *testing.T) {
	if s, ok := Normalize("WWW.Example.COM."); !ok || s != "www.example.com" {
		t.Fatal(s, ok)
	}
	for _, bad := range []string{"", ".", "a..b", "a b", strings.Repeat("a", 64) + ".com", "ex\x00ample.com"} {
		if _, ok := Normalize(bad); ok {
			t.Errorf("%q accepted", bad)
		}
	}
}

func query(name string, typ uint16) []byte {
	m := []byte{0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0}
	for l := range strings.SplitSeq(name, ".") {
		m = append(m, byte(len(l)))
		m = append(m, l...)
	}
	m = append(m, 0)
	m = binary.BigEndian.AppendUint16(m, typ)
	return binary.BigEndian.AppendUint16(m, 1)
}

func TestAnswerRoundTrip(t *testing.T) {
	for _, mode := range []BlockMode{NullIP, NXDomain, NoData} {
		for _, typ := range []uint16{TypeA, TypeAAAA, TypeHTTPS} {
			m := query("Ads.Example.com", typ)
			q, ok := ParseQuery(m)
			if !ok || q.Name != "ads.example.com" || q.Type != typ {
				t.Fatal(q, ok)
			}
			r, ok := ParseResponse(Answer(m, q, mode))
			if !ok || r.Q.ID != 0x1234 || r.Q.Name != "ads.example.com" {
				t.Fatalf("mode %d type %d: %+v %v", mode, typ, r, ok)
			}
			wantAddr := mode == NullIP && typ != TypeHTTPS
			if (len(r.Addrs) == 1) != wantAddr || (wantAddr && !r.Addrs[0].IsUnspecified()) {
				t.Fatalf("mode %d type %d addrs %v", mode, typ, r.Addrs)
			}
			if (r.RCode == 3) != (mode == NXDomain) {
				t.Fatalf("rcode %d", r.RCode)
			}
		}
	}
}

func TestResponseCNAMEAndECH(t *testing.T) {
	m := query("www.shop.example", TypeHTTPS)
	binary.BigEndian.PutUint16(m[2:], 0x8180)
	binary.BigEndian.PutUint16(m[6:], 2)
	// CNAME www.shop.example -> t.tracker.example (pointer to question name)
	m = append(m, 0xc0, 12, 0, 5, 0, 1, 0, 0, 0, 60)
	target := []byte{1, 't', 7, 't', 'r', 'a', 'c', 'k', 'e', 'r', 7, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 0}
	m = binary.BigEndian.AppendUint16(m, uint16(len(target)))
	tOff := len(m)
	m = append(m, target...)
	// HTTPS record at the target: priority 1, target ".", alpn h2, ech
	rd := []byte{0, 1, 0, 0, 1, 0, 3, 2, 'h', '2', 0, 5, 0, 2, 0xab, 0xcd}
	m = append(m, 0xc0, byte(tOff), 0, 65, 0, 1, 0, 0, 0, 30)
	m = binary.BigEndian.AppendUint16(m, uint16(len(rd)))
	m = append(m, rd...)
	r, ok := ParseResponse(m)
	if !ok || len(r.CNAMEs) != 1 || r.CNAMEs[0] != "t.tracker.example" || !r.ECH || r.TTL != 30 {
		t.Fatalf("%+v %v", r, ok)
	}
}

func TestPointerLoop(t *testing.T) {
	m := []byte{0, 1, 0x81, 0x80, 0, 1, 0, 1, 0, 0, 0, 0, 0xc0, 12, 0, 1, 0, 1}
	if _, ok := ParseResponse(m); ok {
		t.Fatal("loop accepted")
	}
}

// realClientHello captures the bytes Go's TLS client sends (Go 1.27 offers
// X25519MLKEM768, so it is larger than one 1400-byte segment).
func realClientHello(t testing.TB, sni string) []byte {
	return realClientHelloALPN(t, sni, []string{"h2"})
}

// realClientHelloALPN is realClientHello offering protos (nil: no ALPN).
func realClientHelloALPN(t testing.TB, sni string, protos []string) []byte {
	c, s := net.Pipe()
	go func() {
		cl := tls.Client(c, &tls.Config{ServerName: sni, NextProtos: protos})
		_ = cl.SetDeadline(time.Now().Add(2 * time.Second)) // net.Pipe: never fails
		_ = cl.Handshake()                                  // fails once the reader stops; only the ClientHello is wanted
		_ = c.Close()
	}()
	var buf bytes.Buffer
	_ = s.SetReadDeadline(time.Now().Add(2 * time.Second))
	b := make([]byte, 4096)
	for {
		n, err := s.Read(b)
		buf.Write(b[:n])
		if err != nil || buf.Len() > 5 && buf.Len() >= 5+int(binary.BigEndian.Uint16(buf.Bytes()[3:])) {
			break
		}
	}
	_ = s.Close()
	return buf.Bytes()
}

func TestClientHelloSplit(t *testing.T) {
	ch := realClientHello(t, "Ads.Example.com")
	if len(ch) <= 1400 {
		t.Logf("ClientHello is %d bytes (expected >1400 with ML-KEM)", len(ch))
	}
	h, res := ParseTLSRecords(ch)
	if res != HelloOK || h.SNI != "ads.example.com" || h.ECH {
		t.Fatalf("%+v %v", h, res)
	}
	sawNeedMore := false
	for cut := 1; cut < len(ch); cut += 7 {
		h, res := ParseTLSRecords(ch[:cut])
		switch res {
		case HelloNotTLS:
			t.Fatalf("cut %d: not TLS", cut)
		case HelloNeedMore:
			sawNeedMore = true
		case HelloOK:
			if h.SNI != "ads.example.com" {
				t.Fatalf("cut %d: %q", cut, h.SNI)
			}
		}
	}
	if !sawNeedMore {
		t.Fatal("never asked for more")
	}
	if _, res := ParseTLSRecords([]byte("GET / HTTP/1.1\r\n")); res != HelloNotTLS {
		t.Fatal("http seen as tls")
	}
}

func TestClientHelloALPN(t *testing.T) {
	for _, tc := range []struct {
		protos []string
		h2     bool
	}{
		{[]string{"h2", "http/1.1"}, true}, // OkHttp
		{[]string{"http/1.1"}, false},      // Android HttpURLConnection
		{nil, false},
	} {
		h, res := ParseTLSRecords(realClientHelloALPN(t, "vod.example.com", tc.protos))
		if res != HelloOK || h.SNI != "vod.example.com" {
			t.Fatalf("%v: %+v %v", tc.protos, h, res)
		}
		if strings.Join(h.ALPN, ",") != strings.Join(tc.protos, ",") || h.OffersH2() != tc.h2 {
			t.Fatalf("%v: got %q h2=%v", tc.protos, h.ALPN, h.OffersH2())
		}
	}
	// Malformed lists: never panic, keep what was read before the error.
	for _, b := range [][]byte{nil, {0}, {0, 5, 2, 'h', '2'}, {0, 3, 0, 'x', 'y'}, {0, 3, 9, 'h'}} {
		_ = parseALPN(b)
	}
	if got := parseALPN([]byte{0, 9, 2, 'h', '2', 8, 'h', 't', 't', 'p'}); len(got) != 1 || got[0] != "h2" {
		t.Fatalf("truncated list: %q", got)
	}
}

// RFC 9001 Appendix A.1 client Initial keys for DCID 0x8394c8f03e515708.
func TestQUICKeySchedule(t *testing.T) {
	dcid, _ := hex.DecodeString("8394c8f03e515708")
	_ = dcid
	secret, _ := hkdfExtract(dcid, saltV1)
	client, _ := expandLabel(secret, "client in", 32)
	key, _ := expandLabel(client, "quic key", 16)
	iv, _ := expandLabel(client, "quic iv", 12)
	hp, _ := expandLabel(client, "quic hp", 16)
	if hex.EncodeToString(key) != "1f369613dd76d5467730efcbe3b1a22d" ||
		hex.EncodeToString(iv) != "fa044b2f42a3fd3b46fb255c" ||
		hex.EncodeToString(hp) != "9f50449e04a0e810283a1e9933adedd2" {
		t.Fatalf("key %x iv %x hp %x", key, iv, hp)
	}
}

// sealInitial builds a protected client Initial holding the given CRYPTO
// frames, following RFC 9001 5.3/5.4 (the inverse of ParseQUICInitial).
func sealInitial(t testing.TB, dcid []byte, frames []byte) []byte {
	secret, _ := hkdfExtract(dcid, saltV1)
	client, _ := expandLabel(secret, "client in", 32)
	key, _ := expandLabel(client, "quic key", 16)
	iv, _ := expandLabel(client, "quic iv", 12)
	hp, _ := expandLabel(client, "quic hp", 16)
	for len(frames) < 1162 {
		frames = append(frames, 0) // PADDING to the 1200-byte minimum
	}
	pn := uint32(2)
	hdr := []byte{0xc3, 0, 0, 0, 1, byte(len(dcid))}
	hdr = append(hdr, dcid...)
	hdr = append(hdr, 0, 0) // SCID len 0, token len 0
	plen := 4 + len(frames) + 16
	hdr = append(hdr, 0x40|byte(plen>>8), byte(plen))
	pnOff := len(hdr)
	hdr = binary.BigEndian.AppendUint32(hdr, pn)
	nonce := append([]byte(nil), iv...)
	for i := range 4 {
		nonce[11-i] ^= byte(pn >> (8 * i))
	}
	ab, _ := aes.NewCipher(key)
	aead, _ := cipher.NewGCM(ab)
	pkt := aead.Seal(append([]byte(nil), hdr...), nonce, frames, hdr)
	hb, _ := aes.NewCipher(hp)
	var mask [16]byte
	hb.Encrypt(mask[:], pkt[pnOff+4:pnOff+20])
	pkt[0] ^= mask[0] & 0x0f
	for i := range 4 {
		pkt[pnOff+i] ^= mask[1+i]
	}
	return pkt
}

func cryptoFrame(off int, data []byte) []byte {
	f := []byte{0x06, 0x80, 0, 0, 0}
	binary.BigEndian.PutUint32(f[1:], 0x80000000|uint32(off))
	f = append(f, 0x40|byte(len(data)>>8), byte(len(data)))
	return append(f, data...)
}

func TestQUICInitialSNI(t *testing.T) {
	rec := realClientHello(t, "rr1.googlevideo.com")
	hs := rec[5:] // strip the TLS record header: QUIC carries the bare handshake
	dcid := []byte{1, 2, 3, 4, 5, 6, 7, 8}
	// Chrome-style: split and reordered CRYPTO frames over two packets.
	half := len(hs) / 2
	p1 := sealInitial(t, dcid, append(append([]byte{0x01}, cryptoFrame(half, hs[half:])...), 0x01))
	p2 := sealInitial(t, dcid, cryptoFrame(0, hs[:half]))
	parts := map[uint64][]byte{}
	for _, p := range [][]byte{p1, p2} {
		q, err := ParseQUICInitial(p)
		if err != nil {
			t.Fatal(err)
		}
		maps.Copy(parts, q.Crypto)
	}
	h, res := ParseHandshake(AssembleCrypto(parts))
	if res != HelloOK || h.SNI != "rr1.googlevideo.com" {
		t.Fatalf("%+v %v", h, res)
	}
	p1[30] ^= 1 // corrupt: must fail authentication, not panic
	if _, err := ParseQUICInitial(p1); err == nil {
		t.Fatal("corrupt packet accepted")
	}
}

func BenchmarkMatch(b *testing.B) {
	var sb strings.Builder
	for i := range 250000 {
		sb.WriteString("host")
		sb.WriteString(hex.EncodeToString([]byte{byte(i), byte(i >> 8), byte(i >> 16)}))
		sb.WriteString(".example.com\n")
	}
	l, _, _, _ := ParseList(sb.String())
	b.ResetTimer()
	for b.Loop() {
		l.Match("a.b.c.rr3---sn-abc.googlevideo.com")
	}
}

func TestListAddrs(t *testing.T) {
	in := "# c\n1.1.1.1\n2606:4700:4700::1111 # cf\n0.0.0.0 ads.example\n127.0.0.1\n::\nfe80::1%eth0\nexample.com\n1.2.3\n"
	l, addrs, kept, _, err := ParseListAddrsReader(strings.NewReader(in))
	if err != nil {
		t.Fatal(err)
	}
	if len(addrs) != 2 || addrs[0].String() != "1.1.1.1" || addrs[1].String() != "2606:4700:4700::1111" {
		t.Fatalf("addrs %v", addrs)
	}
	if _, ok := l.Match("1.1.1.1"); ok {
		t.Fatal("an address line was hashed as a domain")
	}
	for _, d := range []string{"ads.example", "example.com"} {
		if _, ok := l.Match(d); !ok {
			t.Fatalf("%s missing", d)
		}
	}
	if kept != 3 { // ads.example, example.com, "1.2.3" (a plausible name); never 127.0.0.1
		t.Fatalf("kept %d", kept)
	}
}
