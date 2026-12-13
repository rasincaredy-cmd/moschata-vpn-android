package main

import (
	"context"
	"fmt"
	"io"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/pion/turn/v5"
)

// Транспорт до TURN-relay VK. Сама TURN/RTP-obfs логика от него не зависит,
// меняется только то, как телефон доходит до сервера VK:
//   - udp: как раньше;
//   - tcp: STUN/ChannelData поверх обычного TCP (turn.NewSTUNConn).
//
// TURN по TLS проверяли: VK не выдаёт turns:-адресов и не принимает TLS на
// своих TURN-серверах, поэтому такого транспорта нет.
const (
	turnTransportUDP = "udp"
	turnTransportTCP = "tcp"

	defaultTURNPort      = "3478"
	turnDialTimeout      = 10 * time.Second
	turnEndpointCooldown = 45 * time.Second
)

// turnEndpointHealth отслеживает временно деградировавшие TURN-релеи,
// чтобы при переподключении воркер не бился в один и тот же проблемный узел.
type turnEndpointHealth struct {
	mu       sync.Mutex
	failures map[string]time.Time
}

var turnHealth = &turnEndpointHealth{
	failures: make(map[string]time.Time),
}

func (h *turnEndpointHealth) markFailed(addr string, now time.Time) {
	if addr == "" {
		return
	}
	h.mu.Lock()
	h.failures[addr] = now.Add(turnEndpointCooldown)
	h.mu.Unlock()
}

func (h *turnEndpointHealth) markHealthy(addr string) {
	if addr == "" {
		return
	}
	h.mu.Lock()
	delete(h.failures, addr)
	h.mu.Unlock()
}

func (h *turnEndpointHealth) cooldownUntil(addr string, now time.Time) (time.Time, bool) {
	if addr == "" {
		return time.Time{}, false
	}
	h.mu.Lock()
	until, ok := h.failures[addr]
	if ok && !now.Before(until) {
		delete(h.failures, addr)
		ok = false
		until = time.Time{}
	}
	h.mu.Unlock()
	return until, ok
}

func (h *turnEndpointHealth) reset() {
	h.mu.Lock()
	clear(h.failures)
	h.mu.Unlock()
}

func normalizeTurnTransport(s string) string {
	if strings.EqualFold(strings.TrimSpace(s), turnTransportTCP) {
		return turnTransportTCP
	}
	return turnTransportUDP
}

// turnURLsToAddresses приводит turn_server.urls из ответа VK к виду host:port.
func turnURLsToAddresses(urls []string) []string {
	var addresses []string
	for _, urlStr := range urls {
		clean := strings.Split(strings.TrimSpace(urlStr), "?")[0]
		address := strings.TrimPrefix(strings.TrimPrefix(clean, "turn:"), "turns:")
		if address != "" {
			addresses = append(addresses, address)
		}
	}
	return addresses
}

// splitHostPortDefault — net.SplitHostPort, но допускает адрес без порта.
func splitHostPortDefault(s, defPort string) (string, string, error) {
	s = strings.TrimSpace(s)
	if s == "" {
		return "", "", fmt.Errorf("пустой адрес")
	}
	if host, port, err := net.SplitHostPort(s); err == nil {
		if host == "" {
			return "", "", fmt.Errorf("пустой хост в %q", s)
		}
		return host, port, nil
	}
	host := strings.TrimSuffix(strings.TrimPrefix(s, "["), "]")
	if strings.ContainsAny(host, "[]") {
		return "", "", fmt.Errorf("некорректный адрес %q", s)
	}
	return host, defPort, nil
}

// parseTurnHosts разбирает список своих TURN-адресов из -turn
// ("1.2.3.4, 5.6.7.8:3478, [2001:db8::1]:443").
func parseTurnHosts(s string) []string {
	var hosts []string
	for _, part := range strings.FieldsFunc(s, func(r rune) bool {
		return r == ',' || r == ';' || r == ' ' || r == '\n' || r == '\t'
	}) {
		if part = strings.TrimSpace(part); part != "" {
			hosts = append(hosts, part)
		}
	}
	return hosts
}

// turnTarget — куда и как подключаться к TURN для одной сессии.
type turnTarget struct {
	Addr      string // host:port для dial и для turn.ClientConfig
	Transport string
}

// turnSegmentKey возвращает ключ сетевого сегмента (/24 для IPv4, /48 для IPv6
// или домен), чтобы распределять воркеры по разным сегментам сети.
func turnSegmentKey(entry string) string {
	host, _, err := splitHostPortDefault(entry, defaultTURNPort)
	if err != nil {
		return entry
	}
	ip := net.ParseIP(host)
	if ip == nil {
		return strings.ToLower(host)
	}
	if v4 := ip.To4(); v4 != nil {
		return fmt.Sprintf("%d.%d.%d", v4[0], v4[1], v4[2])
	}
	v6 := ip.To16()
	return fmt.Sprintf("%02x%02x:%02x%02x:%02x%02x", v6[0], v6[1], v6[2], v6[3], v6[4], v6[5])
}

// spreadTurnEntriesBySubnet перемешивает TURN-адреса по разным сетевым сегментам
// в round-robin порядке, сохраняя исходный порядок внутри каждого сегмента.
func spreadTurnEntriesBySubnet(entries []string) []string {
	if len(entries) <= 2 {
		return entries
	}
	var segmentOrder []string
	buckets := make(map[string][]string)
	for _, entry := range entries {
		seg := turnSegmentKey(entry)
		if _, exists := buckets[seg]; !exists {
			segmentOrder = append(segmentOrder, seg)
		}
		buckets[seg] = append(buckets[seg], entry)
	}
	if len(segmentOrder) <= 1 {
		return entries
	}
	out := make([]string, 0, len(entries))
	for len(out) < len(entries) {
		for _, seg := range segmentOrder {
			q := buckets[seg]
			if len(q) == 0 {
				continue
			}
			out = append(out, q[0])
			buckets[seg] = q[1:]
		}
	}
	return out
}

// selectTurnTarget выбирает TURN-адрес для сессии idx: адреса распределяются по
// разным сетевым сегментам и обходят временно деградировавшие релеи.
// Свои адреса (tp.Hosts) заменяют хост VK, тоже по кругу между сессиями;
// порт из своего адреса важнее -port, а -port важнее порта VK.
func selectTurnTarget(tp *TurnParams, entries []string, idx int) (turnTarget, error) {
	if len(entries) == 0 {
		return turnTarget{}, fmt.Errorf("нет TURN URL в учетных данных")
	}
	if idx < 0 {
		idx = -idx
	}

	spreadEntries := spreadTurnEntriesBySubnet(entries)
	spreadHosts := spreadTurnEntriesBySubnet(tp.Hosts)
	candidatesCount := len(spreadEntries)
	if len(spreadHosts) > candidatesCount {
		candidatesCount = len(spreadHosts)
	}

	buildCandidate := func(pos int) (turnTarget, error) {
		entry := spreadEntries[pos%len(spreadEntries)]
		host, port, err := splitHostPortDefault(entry, defaultTURNPort)
		if err != nil {
			return turnTarget{}, fmt.Errorf("разбор TURN URL %q: %w", entry, err)
		}
		if tp.Port != "" {
			port = tp.Port
		}
		if len(spreadHosts) > 0 {
			h, p, err := splitHostPortDefault(spreadHosts[pos%len(spreadHosts)], "")
			if err != nil {
				return turnTarget{}, fmt.Errorf("свой TURN-адрес: %w", err)
			}
			host = h
			if p != "" {
				port = p
			}
		}
		return turnTarget{
			Addr:      net.JoinHostPort(host, port),
			Transport: normalizeTurnTransport(tp.Transport),
		}, nil
	}

	now := time.Now()
	var fallback turnTarget
	var earliestUntil time.Time
	hasFallback := false

	for offset := 0; offset < candidatesCount; offset++ {
		cand, err := buildCandidate(idx + offset)
		if err != nil {
			return turnTarget{}, err
		}
		until, cooling := turnHealth.cooldownUntil(cand.Addr, now)
		if !cooling {
			return cand, nil
		}
		if !hasFallback || until.Before(earliestUntil) {
			fallback = cand
			earliestUntil = until
			hasFallback = true
		}
	}
	return fallback, nil
}

// connectedUDPConn — обёртка для connected UDP socket → PacketConn
type connectedUDPConn struct{ *net.UDPConn }

func (c *connectedUDPConn) WriteTo(p []byte, _ net.Addr) (int, error) { return c.Write(p) }

// dialTURNConn открывает сокет до TURN-сервера и оборачивает его в
// net.PacketConn, которого ждёт turn.ClientConfig.Conn.
//
// TCP использует штатный turn.NewSTUNConn из pion/turn (см.
// examples/turn-client/tcp): он сам разбирает STUN/ChannelData framing поверх
// потока. Нужен на сетях (замечено на Ростелекоме), где UDP до TURN-relay
// душится, а TCP проходит — сравни github.com/anton48/vk-turn-proxy-ios,
// который к той же VK/OK TURN-инфре по умолчанию ходит через TCP.
func dialTURNConn(ctx context.Context, t turnTarget) (net.PacketConn, io.Closer, error) {
	if t.Transport == turnTransportTCP {
		d := net.Dialer{Timeout: turnDialTimeout}
		c, err := d.DialContext(ctx, "tcp", t.Addr)
		if err != nil {
			return nil, nil, fmt.Errorf("подключение TURN TCP: %w", err)
		}
		return turn.NewSTUNConn(c), c, nil
	}
	resolved, err := net.ResolveUDPAddr("udp", t.Addr)
	if err != nil {
		return nil, nil, fmt.Errorf("резолв TURN: %w", err)
	}
	c, err := net.DialUDP("udp", nil, resolved)
	if err != nil {
		return nil, nil, fmt.Errorf("подключение TURN UDP: %w", err)
	}
	_ = c.SetReadBuffer(socketBufSize)
	_ = c.SetWriteBuffer(socketBufSize)
	return &connectedUDPConn{c}, c, nil
}
