// Package hydraspoof — движок обхода DPI SpoofDPI для iOS (0.8.6).
//
// На ПК и Android `spoofdpi` запускается подпроцессом (DpiSidecar). Расширение VPN на iOS подпроцессы запрещает,
// поэтому сервер SpoofDPI (github.com/xvzc/spoofdpi, Apache-2.0) работает внутри того же процесса, что и
// расширение: общий gomobile-бинарь с libbox sing-box (ios/Bridge/build.sh). Аргументы команды — те же,
// что у подпроцесса на других платформах (DpiArgs.build), чтобы стратегия была переносима между устройствами.
// Вход в сервер — github.com/xvzc/spoofdpi/inprocess (scripts/spoofdpi-hydra.patch): runApp без сигналов,
// терминала и настройки сети.
//
// В процессе один сервер: Start останавливает предыдущий перед запуском нового.
package hydraspoof

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/xvzc/spoofdpi/inprocess"
)

// logLimit — сколько последних байт журнала сервера держать (для экрана «Логи» и сообщений об ошибке).
const logLimit = 16 << 10

// stopWait — сколько ждать окончания сервера после остановки: остановка закрывает его соединения сразу,
// так что обычно он возвращается мгновенно; запас — на застрявшие обработчики.
const stopWait = 3 * time.Second

// run — запуск сервера внутри процесса; тесты подменяют его заглушкой.
var run = inprocess.Run

var (
	mu     sync.Mutex
	cancel context.CancelFunc
	done   chan struct{} // закрывается, когда запуск вернулся
	result chan error    // результат запуска
	logMu  sync.Mutex
	log    []byte
)

// Start запускает сервер с аргументами argsJSON — JSON-массив строк, аргументы команды `spoofdpi` без имени
// программы, — и ждёт до waitMillis, пока он начнёт слушать. Готовность сообщает сам сервер в момент, когда
// его прослушиватель создан: подключение к порту ничего не доказывает, отвечать может чужой прослушиватель.
// Ошибка команды (неизвестный флаг, занятый порт) возвращается сразу, с хвостом журнала сервера.
//
// В процессе расширения сервер слушает только петлю и работает только как socks5: с другими аргументами
// Start возвращает ошибку, не запуская его.
//
// Start блокирует до готовности; Stop и IsRunning из другого потока ждут его окончания.
func Start(argsJSON string, waitMillis int) error {
	args, err := parseArgs(argsJSON)
	if err != nil {
		return err
	}
	if err := checkSocks5OnLoopback(args); err != nil {
		return err
	}

	mu.Lock()
	defer mu.Unlock()
	stopLocked()
	clearLog()

	ctx, c := context.WithCancel(context.Background())
	res := make(chan error, 1)
	fin := make(chan struct{})
	ready := make(chan string, 1)
	go func() {
		defer close(fin)
		res <- run(ctx, args, logRing{}, func(addr string) {
			select {
			case ready <- addr:
			default:
			}
		})
	}()
	cancel, done, result = c, fin, res

	if waitMillis < 1000 {
		waitMillis = 1000
	}
	timer := time.NewTimer(time.Duration(waitMillis) * time.Millisecond)
	defer timer.Stop()
	select {
	case <-ready:
		return nil
	case <-done:
		// Запуск закончился раньше, чем сервер начал слушать.
		c()
		err := <-result
		cancel, done, result = nil, nil, nil
		return runError(err)
	case <-timer.C:
		addr := flagValue(args, "--listen-addr")
		stopLocked()
		return fmt.Errorf("spoofdpi: сервер на %s не начал слушать за %d мс%s", addr, waitMillis, logTail())
	}
}

// Stop останавливает сервер и ждёт до 3 секунд, пока он отпустит порт (ничего не делает, если он не запущен).
func Stop() {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
}

// IsRunning — сервер запущен и ещё не остановлен.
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

// Logs — последние строки журнала сервера (не больше logLimit байт).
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
		return nil, fmt.Errorf("spoofdpi: arguments: %w", err)
	}
	if len(args) == 0 {
		return nil, errors.New("spoofdpi: arguments: none")
	}
	return args, nil
}

// checkSocks5OnLoopback требует режим socks5 и адрес петли у --listen-addr: другое в процессе расширения
// не запускается (прокси, доступный извне, или настройка сети — ими ведает расширение, а не движок).
// Повторённый флаг берётся последним, как его читает команда.
func checkSocks5OnLoopback(args []string) error {
	if flagValue(args, "--app-mode") != "socks5" {
		return errors.New("spoofdpi: arguments: сервер запускается только как socks5")
	}
	addr := flagValue(args, "--listen-addr")
	host, _, err := net.SplitHostPort(addr)
	if err != nil {
		return fmt.Errorf("spoofdpi: arguments: --listen-addr должен быть «адрес:порт», а не %q", addr)
	}
	if ip := net.ParseIP(host); ip == nil || !ip.IsLoopback() {
		return fmt.Errorf("spoofdpi: arguments: --listen-addr должен быть на петле (127.0.0.1), а не %q", addr)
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

// runError — ошибка сервера с хвостом журнала (последние строки объясняют причину).
func runError(err error) error {
	if err == nil {
		return errors.New("spoofdpi: сервер остановился до открытия порта" + logTail())
	}
	return fmt.Errorf("spoofdpi: %w%s", err, logTail())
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

// logRing — журнал сервера: держит только последние logLimit байт.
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
