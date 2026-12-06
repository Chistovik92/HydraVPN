// Package hydrawdtt — клиент WDTT (qWDTT) для iOS (0.8.6).
//
// На ПК и Android клиент — подпроцесс (`-mode socks` → локальный SOCKS5 → sing-box). Расширение VPN на iOS
// подпроцессы запрещает, поэтому клиент github.com/SpaceNeuroX/proxy-turn-vk-android (GPL-3.0) с патчем
// scripts/wdtt-hydra.patch работает внутри того же процесса, что и расширение: общий gomobile-бинарь с libbox
// sing-box (ios/Bridge/build.sh). Аргументы — те же, что у подпроцесса на других платформах (WdttArgs.build),
// чтобы профиль был переносим между устройствами.
//
// В процессе один клиент: Start останавливает предыдущий перед запуском нового.
package hydrawdtt

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"strings"
	"sync"
	"time"

	wdtt "wg-turn-client"
)

// logLimit — сколько последних байт журнала клиента держать (для вкладки WDTT и сообщений об ошибке).
const logLimit = 32 << 10

// stopWait — сколько ждать окончания клиента после остановки (воркеры закрывают relay по отмене контекста).
const stopWait = 5 * time.Second

// readyMark — строка журнала клиента, которой он сообщает, что SOCKS5 открыт (после получения конфигурации WireGuard).
const readyMark = "[SOCKS] listening"

// realRun — настоящий клиент (пакет wdtt); run — то, что вызывает Start (тесты подменяют его заглушкой).
var realRun = func(ctx context.Context, args []string, out io.Writer) int {
	return wdtt.Run(ctx, wdtt.Options{Args: args, Output: out})
}

var run = realRun

var (
	mu     sync.Mutex
	cancel context.CancelFunc
	done   chan struct{} // закрывается, когда запуск вернулся
	result chan int      // код возврата
	logMu  sync.Mutex
	log    []byte
)

// Start запускает клиента с аргументами argsJSON — JSON-массив строк, аргументы команды без имени программы, — и
// ждёт до waitMillis, пока он откроет SOCKS5. Готовность сообщает сам клиент строкой "[SOCKS] listening":
// до этого он регистрирует гостя VK Teams и получает конфигурацию WireGuard, так что открытый порт ничего
// не доказывает. Ошибка запуска (нет -peer, неверный аргумент) возвращается сразу, с хвостом журнала.
//
// Клиент запускается только как SOCKS5 на петле: с другими аргументами Start возвращает ошибку.
// Start блокирует до готовности; Stop и IsRunning из другого потока ждут его окончания.
func Start(argsJSON string, waitMillis int) error {
	args, err := parseArgs(argsJSON)
	if err != nil {
		return err
	}
	if err := checkSocksOnLoopback(args); err != nil {
		return err
	}

	mu.Lock()
	defer mu.Unlock()
	stopLocked()
	clearLog()

	ctx, c := context.WithCancel(context.Background())
	res := make(chan int, 1)
	fin := make(chan struct{})
	go func() {
		defer close(fin)
		res <- run(ctx, args, logRing{})
	}()
	cancel, done, result = c, fin, res

	if waitMillis < 1000 {
		waitMillis = 1000
	}
	timer := time.NewTimer(time.Duration(waitMillis) * time.Millisecond)
	defer timer.Stop()
	for {
		if logHas(readyMark) {
			return nil
		}
		select {
		case <-done:
			// Запуск закончился раньше, чем клиент открыл SOCKS5.
			code := <-result
			cancel, done, result = nil, nil, nil
			return fmt.Errorf("wdtt: клиент остановился до открытия SOCKS5 (код %d)%s", code, logTail())
		case <-timer.C:
			addr := flagValue(args, "-socks")
			stopLocked()
			return fmt.Errorf("wdtt: клиент не открыл SOCKS5 на %s за %d мс%s", addr, waitMillis, logTail())
		case <-time.After(150 * time.Millisecond):
		}
	}
}

// Stop останавливает клиента и ждёт до 5 секунд его окончания (ничего не делает, если он не запущен).
func Stop() {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
}

// IsRunning — клиент запущен и ещё не остановлен (SOCKS5 при этом может быть ещё не готов).
func IsRunning() bool {
	mu.Lock()
	defer mu.Unlock()
	if done == nil {
		return false
	}
	select {
	case <-done:
		return false
	default:
		return true
	}
}

// IsReady — клиент открыл SOCKS5 и ещё работает.
func IsReady() bool {
	return IsRunning() && logHas(readyMark)
}

// logHas — есть ли строка mark в журнале клиента (готовность клиент сообщает только журналом).
func logHas(mark string) bool {
	logMu.Lock()
	defer logMu.Unlock()
	return strings.Contains(string(log), mark)
}

// Logs — последние строки журнала клиента (не больше logLimit байт).
func Logs() string {
	logMu.Lock()
	defer logMu.Unlock()
	return string(log)
}

// stopLocked останавливает текущий запуск, если он есть, и ждёт до stopWait его окончания.
func stopLocked() {
	if cancel == nil {
		return
	}
	cancel()
	select {
	case <-done:
	case <-time.After(stopWait):
	}
	cancel, done, result = nil, nil, nil
}

// parseArgs разбирает argsJSON в аргументы команды.
func parseArgs(argsJSON string) ([]string, error) {
	var args []string
	if err := json.Unmarshal([]byte(argsJSON), &args); err != nil {
		return nil, fmt.Errorf("wdtt: arguments: %w", err)
	}
	if len(args) == 0 {
		return nil, errors.New("wdtt: arguments: none")
	}
	return args, nil
}

// checkSocksOnLoopback требует режим socks и адрес петли у -socks: другое в процессе расширения не запускается.
// Повторённый флаг берётся последним, как его читает команда.
func checkSocksOnLoopback(args []string) error {
	if flagValue(args, "-mode") != "socks" {
		return errors.New("wdtt: arguments: клиент запускается только с -mode socks")
	}
	addr := flagValue(args, "-socks")
	host, _, err := net.SplitHostPort(addr)
	if err != nil {
		return fmt.Errorf("wdtt: arguments: -socks должен быть «адрес:порт», а не %q", addr)
	}
	if ip := net.ParseIP(host); ip == nil || !ip.IsLoopback() {
		return fmt.Errorf("wdtt: arguments: -socks должен быть на петле (127.0.0.1), а не %q", addr)
	}
	return nil
}

// flagValue — значение флага name в args (последнее); "" без флага или без значения.
func flagValue(args []string, name string) string {
	v := ""
	for i := 0; i+1 < len(args); i++ {
		if args[i] == name {
			v = args[i+1]
		}
	}
	return v
}

// logTail — до трёх последних строк журнала, для сообщения об ошибке.
func logTail() string {
	lines := strings.Split(strings.TrimSpace(Logs()), "\n")
	var tail []string
	for i := len(lines) - 1; i >= 0 && len(tail) < 3; i-- {
		if s := strings.TrimSpace(lines[i]); s != "" {
			tail = append([]string{s}, tail...)
		}
	}
	if len(tail) == 0 {
		return ""
	}
	return " (" + strings.Join(tail, " · ") + ")"
}

// logRing — журнал клиента: держит только последние logLimit байт.
type logRing struct{}

func (logRing) Write(p []byte) (int, error) {
	logMu.Lock()
	defer logMu.Unlock()
	log = append(log, p...)
	if len(log) > logLimit {
		log = append([]byte(nil), log[len(log)-logLimit:]...)
	}
	return len(p), nil
}

func clearLog() {
	logMu.Lock()
	defer logMu.Unlock()
	log = nil
}
