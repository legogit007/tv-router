package tvroute

// IPv6 for apps whose tunnel has none.
//
// The VPN interface always carries an IPv6 address and a ::/0 route, so
// Android tells every routed app that IPv6 works. When an app's country
// config has no IPv6 address, those packets can't go anywhere. Before
// 0.10.3 they were dropped silently, so an app that tried IPv6 first waited
// for a connect timeout before falling back to IPv4. Now:
//   - AAAA lookups get NOERROR with no records (RFC 2308 "NODATA"), so the
//     app never learns an IPv6 address to try;
//   - an IPv6 packet that still arrives (hard-coded address, cached answer)
//     is refused at once: TCP with a RST, UDP with ICMPv6 "no route to
//     destination" (RFC 4443 3.1, code 0).
// Nothing is sent outside the VPN in either case.

import (
	"encoding/binary"

	"github.com/legogit007/tv-router/golib/filter"
)

// noAAAA answers a UDP DNS query for AAAA (class IN) with NODATA from the
// address the app asked. Anything else returns nil (not handled).
func noAAAA(p pkt) []byte {
	if p.proto != protoUDP || len(p.b) < p.l4+8 {
		return nil
	}
	payload := p.b[p.l4+8:]
	q, ok := filter.ParseQuery(payload)
	if !ok || q.Type != filter.TypeAAAA || q.Class != 1 {
		return nil
	}
	return buildUDP(p.dst, p.src, p.dport, p.sport, filter.Answer(payload, q, filter.NoData))
}

// refuseV6 builds the immediate refusal for an IPv6 packet the app's tunnel
// can't carry: a TCP RST, or an ICMPv6 destination unreachable for UDP.
func refuseV6(p pkt) []byte {
	if !p.v6 {
		return nil
	}
	if p.proto == protoTCP {
		return tcpReset(p)
	}
	return icmp6Unreachable(p)
}

// icmpv6MinMTU is the IPv6 minimum MTU; an ICMPv6 error must not exceed it
// (RFC 4443 2.4(c)).
const icmpv6MinMTU = 1280

// icmp6Unreachable builds ICMPv6 type 1 code 0 ("no route to destination")
// about packet p, sent back to p's source. It quotes as much of p as fits
// in 1280 bytes (RFC 4443 3.1). The error comes from p's destination
// address; the kernel matches it to the socket by the quoted packet.
func icmp6Unreachable(p pkt) []byte {
	quote := p.b
	if limit := icmpv6MinMTU - 40 - 8; len(quote) > limit {
		quote = quote[:limit]
	}
	body := 8 + len(quote)
	out := make([]byte, 40+body)
	out[0] = 6 << 4
	binary.BigEndian.PutUint16(out[4:], uint16(body))
	out[6] = protoICMPv6
	out[7] = 64
	copy(out[8:], p.dst.AsSlice())
	copy(out[24:], p.src.AsSlice())
	m := out[40:]
	m[0] = 1 // destination unreachable
	m[1] = 0 // no route to destination
	copy(m[8:], quote)
	var ph []byte
	ph = append(ph, p.dst.AsSlice()...)
	ph = append(ph, p.src.AsSlice()...)
	ph = append(ph, byte(body>>24), byte(body>>16), byte(body>>8), byte(body), 0, 0, 0, protoICMPv6)
	sum := uint32(onesSum(ph, 0)) + uint32(onesSum(m, 0))
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	binary.BigEndian.PutUint16(m[2:], ^uint16(sum))
	return out
}

const protoICMPv6 = 58
