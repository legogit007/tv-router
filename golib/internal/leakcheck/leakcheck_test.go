package leakcheck

import (
	"testing"
	"time"
)

// TestDetectsLeak proves the check works: a goroutine blocked forever on a
// channel nobody else holds must be reported. It runs last-in-package logic
// itself instead of using Main, since it leaks on purpose.
func TestDetectsLeak(t *testing.T) {
	before, _, err := Count()
	if err != nil {
		t.Fatal(err)
	}
	started := make(chan struct{})
	go func() {
		ch := make(chan int) // unreachable from anywhere else
		close(started)
		<-ch
	}()
	<-started
	time.Sleep(10 * time.Millisecond) // let it block
	after, text, err := Count()
	if err != nil {
		t.Fatal(err)
	}
	if after <= before {
		t.Fatalf("leak not detected: before %d, after %d\n%s", before, after, text)
	}
}
