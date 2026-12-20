package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"strconv"
	"strings"
	"time"
)

// Only one ready relay asks for the configuration. If its first datagram
// is lost, hand the request to another relay without waiting for keepalive.
const configReadTimeout = 3 * time.Second

type configGate struct {
	slot   chan struct{}
	output chan<- string
	denied bool // published by closing slot
}

func newConfigGate(output chan<- string) *configGate {
	g := &configGate{slot: make(chan struct{}, 1), output: output}
	g.slot <- struct{}{}
	return g
}

var errConfigDenied = errors.New("configuration request denied")

// The result is true only for the relay that received the server configuration.
func (g *configGate) authenticate(ctx context.Context, conn net.Conn, raw bool, port, device, password string) (bool, error) {
	select {
	case <-ctx.Done():
		return false, ctx.Err()
	case _, pending := <-g.slot:
		if !pending {
			if g.denied {
				return false, errConfigDenied
			}
			if err := ctx.Err(); err != nil {
				return false, err
			}
			return false, SendAuth(conn, device, password)
		}
	}

	delivered := false
	defer func() {
		if delivered || g.denied {
			close(g.slot)
		} else {
			g.slot <- struct{}{}
		}
	}()
	if err := ctx.Err(); err != nil {
		return false, err
	}
	log.Print("[CONFIG] Запрос настроек туннеля")
	var conf string
	var err error
	if raw {
		var ip, dns string
		var mtu int
		ip, dns, mtu, err = RequestRawConfig(conn, device, password)
		if err == nil && ip != "" {
			conf = fmt.Sprintf("RAWCONF:%s|%s|%d", ip, dns, mtu)
		}
	} else {
		conf, err = RequestConfig(conn, port, device, password)
	}
	if err != nil {
		g.denied = strings.Contains(err.Error(), "FATAL_AUTH")
		return false, err
	}
	if conf == "" {
		return false, errors.New("сервер пока не выдал настройки туннеля")
	}
	select {
	case g.output <- conf:
		delivered = true
		return true, nil
	case <-ctx.Done():
		return false, ctx.Err()
	}
}

// RequestConfig запрашивает WireGuard конфиг через DTLS-соединение.
func RequestConfig(conn net.Conn, localPort, deviceID, password string) (string, error) {
	payload := fmt.Sprintf("GETCONF:%s|%s|%s", localPort, deviceID, password)
	if _, err := conn.Write([]byte(payload)); err != nil {
		return "", fmt.Errorf("отправка GETCONF: %w", err)
	}

	b := make([]byte, 4096)
	if err := conn.SetReadDeadline(time.Now().Add(configReadTimeout)); err != nil {
		return "", fmt.Errorf("установка дедлайна: %w", err)
	}
	n, err := conn.Read(b)
	_ = conn.SetReadDeadline(time.Time{})
	if err != nil {
		return "", fmt.Errorf("чтение ответа конфига: %w", err)
	}

	resp := string(b[:n])
	if resp == "NOCONF" {
		return "", nil
	}

	if strings.HasPrefix(resp, "DENIED:") {
		reason := strings.TrimPrefix(resp, "DENIED:")
		switch reason {
		case "wrong_password":
			return "", fmt.Errorf("FATAL_AUTH: неверный пароль подключения")
		case "expired":
			return "", fmt.Errorf("FATAL_AUTH: срок действия пароля истёк")
		case "device_mismatch":
			return "", fmt.Errorf("FATAL_AUTH: пароль привязан к другому устройству")
		default:
			return "", fmt.Errorf("FATAL_AUTH: доступ запрещён (%s)", reason)
		}
	}

	return resp, nil
}

// SendAuth отправляет команду авторизации, чтобы сервер мог связать соединение с устройством
func SendAuth(conn net.Conn, deviceID, password string) error {
	payload := fmt.Sprintf("AUTH:%s|%s", deviceID, password)
	if _, err := conn.Write([]byte(payload)); err != nil {
		return fmt.Errorf("отправка AUTH: %w", err)
	}

	return nil
}

// RequestRawConfig запрашивает у сервера конфигурацию для raw-IP режима
// (без WireGuard) — сервер отвечает "RAWCONF:ip|dns|mtu" (см. server/raw.go
// handleConnRaw). ip пусто на первый вызов, если сервер ещё не назначил его.
func RequestRawConfig(conn net.Conn, deviceID, password string) (ip, dnsCSV string, mtu int, err error) {
	payload := fmt.Sprintf("GETCONF_RAW:%s|%s", deviceID, password)
	if _, err = conn.Write([]byte(payload)); err != nil {
		return "", "", 0, fmt.Errorf("отправка GETCONF_RAW: %w", err)
	}

	b := make([]byte, 4096)
	if err = conn.SetReadDeadline(time.Now().Add(configReadTimeout)); err != nil {
		return "", "", 0, fmt.Errorf("установка дедлайна: %w", err)
	}
	n, readErr := conn.Read(b)
	_ = conn.SetReadDeadline(time.Time{})
	if readErr != nil {
		return "", "", 0, fmt.Errorf("чтение ответа RAWCONF: %w", readErr)
	}

	resp := string(b[:n])
	if resp == "NOCONF" {
		return "", "", 0, nil
	}
	if strings.HasPrefix(resp, "DENIED:") {
		reason := strings.TrimPrefix(resp, "DENIED:")
		switch reason {
		case "wrong_password":
			return "", "", 0, fmt.Errorf("FATAL_AUTH: неверный пароль подключения")
		case "expired":
			return "", "", 0, fmt.Errorf("FATAL_AUTH: срок действия пароля истёк")
		case "device_mismatch":
			return "", "", 0, fmt.Errorf("FATAL_AUTH: пароль привязан к другому устройству")
		default:
			return "", "", 0, fmt.Errorf("FATAL_AUTH: доступ запрещён (%s)", reason)
		}
	}
	if !strings.HasPrefix(resp, "RAWCONF:") {
		return "", "", 0, fmt.Errorf("неожиданный ответ RAWCONF: %q", resp)
	}

	parts := strings.Split(strings.TrimPrefix(resp, "RAWCONF:"), "|")
	if len(parts) != 3 {
		return "", "", 0, fmt.Errorf("некорректный формат RAWCONF: %q", resp)
	}
	mtuVal, convErr := strconv.Atoi(strings.TrimSpace(parts[2]))
	if convErr != nil {
		return "", "", 0, fmt.Errorf("некорректный MTU в RAWCONF: %q", parts[2])
	}
	return strings.TrimSpace(parts[0]), strings.TrimSpace(parts[1]), mtuVal, nil
}
