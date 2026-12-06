package tvroute

import "golang.zx2c4.com/wireguard/tun"

// openTUN wraps the VpnService file descriptor the same way the official
// wireguard-android backend does (tun.CreateUnmonitoredTUNFromFD).
// GOOS=android builds include _linux files.
func openTUN(fd int) (tun.Device, error) {
	dev, _, err := tun.CreateUnmonitoredTUNFromFD(fd)
	return dev, err
}
