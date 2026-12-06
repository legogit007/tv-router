package wgconf

import (
	"errors"
	"net/netip"
	"testing"
)

// FuzzParse: config files come from outside the app, so the parser and
// UAPI renderer must never panic on any input.
func FuzzParse(f *testing.F) {
	f.Add("[Interface]\nPrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\nAddress = 10.2.0.2/32\n[Peer]\nPublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\nEndpoint = 1.2.3.4:51820\nAllowedIPs = 0.0.0.0/0\n")
	f.Add("[Peer]\nEndpoint=[::1]:1\n")
	f.Add("=\n[\n]")
	noNetwork := func(string) (netip.Addr, error) { return netip.Addr{}, errors.New("no network in fuzz") }
	f.Fuzz(func(t *testing.T, s string) {
		if cfg, err := Parse(s); err == nil {
			_, _ = cfg.UAPI(noNetwork)
		}
	})
}
