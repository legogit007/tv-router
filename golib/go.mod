module github.com/legogit007/tv-router/golib

go 1.26.0

toolchain go1.27.5

// Dependency versions are filled in by `go get` / `go mod tidy` (see
// docs/building.md), not typed by hand.

require (
	filippo.io/age v1.4.0
	golang.org/x/crypto v0.60.0
	golang.org/x/mobile v0.0.0-20261117202452-47699113848a
	golang.zx2c4.com/wireguard v0.0.0-20261024220952-b3bc704ef0ee
	gvisor.dev/gvisor v0.0.0-20250503011706-39ed1f5ac29c
)

require (
	filippo.io/hpke v0.4.0 // indirect
	github.com/google/btree v1.1.2 // indirect
	golang.org/x/mod v0.43.0 // indirect
	golang.org/x/net v0.64.0 // indirect
	golang.org/x/sync v0.25.0 // indirect
	golang.org/x/sys v0.50.0 // indirect
	golang.org/x/time v0.7.0 // indirect
	golang.org/x/tools v0.53.0 // indirect
	golang.zx2c4.com/wintun v0.0.0-20230126152724-0fa3db229ce2 // indirect
)

tool (
	golang.org/x/mobile/cmd/gobind
	golang.org/x/mobile/cmd/gomobile
)
