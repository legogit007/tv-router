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
	// The goroutine counts as leaked only once it is parked on ch, which
	// takes a moment after started is closed: check until it shows.
	var after int
	var text string
	for deadline := time.Now().Add(10 * time.Second); time.Now().Before(deadline); time.Sleep(time.Millisecond) {
		if after, text, err = Count(); err != nil {
			t.Fatal(err)
		}
		if after > before {
			return
		}
	}
	t.Fatalf("leak not detected: before %d, after %d\n%s", before, after, text)
}
