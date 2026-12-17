module hydra-wdtt-server

// Модуль ведёт Hydra: у апстрима (SpaceNeuroX/proxy-turn-vk-android, каталог server/) go.mod нет.
// Исходники сервера добавляет scripts/build-wdtt-server.sh в server/ перед сборкой.
go 1.26.0

require (
	github.com/pion/dtls/v3 v3.1.16
	github.com/pion/transport/v4 v4.1.3
	golang.org/x/crypto v0.62.0
	golang.org/x/sys v0.51.0
	golang.zx2c4.com/wireguard v0.0.0-20261024220952-b3bc704ef0ee
)

require (
	github.com/pion/logging v0.2.4 // indirect
	github.com/pion/transport/v5 v5.0.0 // indirect
	golang.org/x/net v0.65.0 // indirect
	golang.zx2c4.com/wintun v0.0.0-20230126152724-0fa3db229ce2 // indirect
)
