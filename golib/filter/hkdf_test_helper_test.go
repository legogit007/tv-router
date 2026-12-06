package filter

import (
	"crypto/hkdf"
	"crypto/sha256"
)

func hkdfExtract(secret, salt []byte) ([]byte, error) { return hkdf.Extract(sha256.New, secret, salt) }
