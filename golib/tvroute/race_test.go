package tvroute

import "testing"

// TestNewFlowPublishedComplete checks that a new flow is fully built (its
// ad-block state included) before other goroutines can find it in the flow
// table. A WireGuard device delivers packets on its own goroutine, so
// fromTunnel may look a flow up the moment fromApps publishes it. Run with
// -race: before the fix, fromApps set flow.ab after releasing the lock and
// the race detector reported the unsynchronized read in fromTunnel.
func TestNewFlowPublishedComplete(t *testing.T) {
	r, tn, _ := labRouter(t, fullConf)
	syn := tcpSeg(t, 41000, 443, tcpSYN, nil)
	synAck := buildPacket(t, false, protoTCP, "203.0.113.7", "10.2.0.2", 443, 41000, nil)

	done := make(chan struct{})
	go func() {
		defer close(done)
		for { // wait until the flow is in the table (synchronized by r.mu)
			r.mu.Lock()
			n := len(r.flows)
			r.mu.Unlock()
			if n > 0 {
				break
			}
		}
		for range 10 {
			r.fromTunnel(tn, append([]byte(nil), synAck...))
		}
	}()
	r.fromApps(syn)
	<-done
	drain(tn)
}
