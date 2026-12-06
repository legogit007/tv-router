package tvroute

import (
	"os"
	"testing"

	"golang.zx2c4.com/wireguard/tun"
)

// discardHost is a VpnService TUN that drops what the router writes.
type discardHost struct{}

func (discardHost) File() *os.File                         { return nil }
func (discardHost) Read([][]byte, []int, int) (int, error) { select {} }
func (discardHost) Write(b [][]byte, _ int) (int, error)   { return len(b), nil }
func (discardHost) MTU() (int, error)                      { return 1500, nil }
func (discardHost) Name() (string, error)                  { return "discard", nil }
func (discardHost) Events() <-chan tun.Event               { return nil }
func (discardHost) Close() error                           { return nil }
func (discardHost) BatchSize() int                         { return 1 }

// An app packet on a known flow, routed into its tunnel and read by
// WireGuard, allocates nothing: the queued copy comes from pktPool and goes
// back once WireGuard has read it.
func TestRoutedPacketAllocatesNothing(t *testing.T) {
	r := NewRouter(nil, &countingOwner{uid: 10001})
	tn := fakeTunnel(r, "UK")
	if err := r.SetUidMap("10001=UK"); err != nil {
		t.Fatal(err)
	}
	pkt := udpFromApp(t, 40000)
	bufs, sizes := [][]byte{make([]byte, 1500)}, []int{0}
	route := func() {
		r.fromApps(pkt)
		if n, err := tn.pipe.Read(bufs, sizes, 0); n != 1 || err != nil {
			t.Fatalf("read %d, %v", n, err)
		}
	}
	route() // first packet: creates the flow
	if sizes[0] != len(pkt) {
		t.Fatalf("WireGuard read %d bytes, want %d", sizes[0], len(pkt))
	}
	if a := testing.AllocsPerRun(1000, route); a != 0 {
		t.Errorf("%.1f allocations per routed packet, want 0", a)
	}
}

// A packet delivered to an app (the busiest direction while streaming)
// allocates nothing either.
func TestDeliveredPacketAllocatesNothing(t *testing.T) {
	r := NewRouter(nil, &countingOwner{uid: 10001})
	r.host = discardHost{}
	pkt := udpFromApp(t, 40000)
	if a := testing.AllocsPerRun(1000, func() { r.writeHost(pkt) }); a != 0 {
		t.Errorf("%.1f allocations per delivered packet, want 0", a)
	}
}

// Packets larger than a pool buffer (the direct exit carries up to
// directMTU) still arrive whole, and their buffer isn't pooled.
func TestPipeLargePacket(t *testing.T) {
	p := newPipeTUN(directMTU, func([]byte) {})
	big := make([]byte, pktBufSize+100)
	for i := range big {
		big[i] = byte(i)
	}
	if !p.pushCopy(big) {
		t.Fatal("push refused")
	}
	big[0] = 0xFF // the queued packet is a copy
	bufs, sizes := [][]byte{make([]byte, directMTU)}, []int{0}
	if n, err := p.Read(bufs, sizes, 0); n != 1 || err != nil || sizes[0] != len(big) || bufs[0][0] != 0 || bufs[0][len(big)-1] != byte(len(big)-1) {
		t.Fatalf("read n=%d err=%v size=%d", n, err, sizes[0])
	}
}
