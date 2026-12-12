package filter

import (
	"fmt"
	"strings"
	"testing"

	"github.com/legogit007/tv-router/golib/internal/quictest"
)

// Benchmarks of the filter's per-lookup and per-connection work. Run with
//
//	go test -run='^$' -bench=. -benchmem -count=10 ./filter
//
// and compare runs with benchstat.

// bigList is a list the size of a real one: 250k names.
func bigList(b *testing.B) string {
	b.Helper()
	var sb strings.Builder
	for i := range 250_000 {
		fmt.Fprintf(&sb, "host%06x.example.com\n", i)
	}
	return sb.String()
}

// One name checked against the list, with its parent domains: done for
// every DNS lookup and every new connection's host name.
func BenchmarkMatch(b *testing.B) {
	l, _, _, err := ParseList(bigList(b))
	if err != nil {
		b.Fatal(err)
	}
	for b.Loop() {
		l.Match("a.b.c.rr3---sn-abc.googlevideo.com")
	}
}

// Loading a 250k-name list, as at every start and list update (a TV has a
// slow CPU and little memory, so bytes and allocations matter here).
func BenchmarkParseList(b *testing.B) {
	text := bigList(b)
	b.SetBytes(int64(len(text)))
	for b.Loop() {
		if _, kept, _, err := ParseList(text); err != nil || kept != 250_000 {
			b.Fatal(kept, err)
		}
	}
}

func BenchmarkParseQuery(b *testing.B) {
	m := query("a.b.c.rr3---sn-abc.googlevideo.com", TypeA)
	for b.Loop() {
		if _, ok := ParseQuery(m); !ok {
			b.Fatal("not parsed")
		}
	}
}

func BenchmarkParseResponse(b *testing.B) {
	m := response("www.example.com", TypeA,
		rr(TypeCNAME, 300, []byte{3, 'c', 'd', 'n', 7, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 3, 'n', 'e', 't', 0}),
		rr(TypeA, 60, []byte{192, 0, 2, 1}), rr(TypeA, 60, []byte{192, 0, 2, 2}))
	for b.Loop() {
		if _, ok := ParseResponse(m); !ok {
			b.Fatal("not parsed")
		}
	}
}

// A real ClientHello (with a post-quantum key share, so over 1.4 kB).
func BenchmarkParseTLSRecords(b *testing.B) {
	ch := realClientHello(b, "rr3---sn-abc.googlevideo.com")
	b.SetBytes(int64(len(ch)))
	for b.Loop() {
		if _, res := ParseTLSRecords(ch); res != HelloOK {
			b.Fatal(res)
		}
	}
}

// Removing the protection of a QUIC Initial and reading its ClientHello.
func BenchmarkQUICInitialSNI(b *testing.B) {
	hs := realClientHello(b, "rr3---sn-abc.googlevideo.com")[5:]
	pkt := quictest.SealInitial([]byte{1, 2, 3, 4, 5, 6, 7, 8}, quictest.CryptoFrame(0, hs))
	b.SetBytes(int64(len(pkt)))
	for b.Loop() {
		q, err := ParseQUICInitial(pkt)
		if err != nil {
			b.Fatal(err)
		}
		if h, res := ParseHandshake(AssembleCrypto(q.Crypto)); res != HelloOK || h.SNI == "" {
			b.Fatal(res)
		}
	}
}
