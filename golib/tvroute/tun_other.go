//go:build !linux

package tvroute

import (
	"errors"

	"golang.zx2c4.com/wireguard/tun"
)

// openTUN is only available on Android/Linux; other platforms build so the
// unit tests can run on a development machine.
func openTUN(int) (tun.Device, error) {
	return nil, errors.New("TUN file descriptors are only supported on Android")
}
