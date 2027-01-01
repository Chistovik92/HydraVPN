//go:build ignore

// Hydra Android FFI: го-хелпер для генерации привязок Libbox через патч-пакет
// scripts/sing-ffi-hydra/internal/bind. Вызывается из scripts/build-libbox.sh.
// Пакет internal/bind в sing-ffi v0.1.0-beta.10 недоступен для импорта извне,
// поэтому хелпер компилируется внутри копии модуля sing-ffi.
package main

import (
	"encoding/json"
	"fmt"
	"os"

	"github.com/sagernet/sing-ffi/internal/bind"
	"github.com/sagernet/sing-ffi/internal/project"
)

func main() {
	var header struct {
		Name     string          `json:"name"`
		Platform json.RawMessage `json:"platform"`
	}
	data, err := os.ReadFile(os.Args[1])
	if err != nil {
		panic(err)
	}
	if err := json.Unmarshal(data, &header); err != nil {
		panic(err)
	}
	var j project.Job
	j.Name = header.Name
	if err := json.Unmarshal(header.Platform, &j.Platform); err != nil {
		panic(err)
	}
	var ex struct {
		Exclude []string `json:"exclude"`
	}
	if err := json.Unmarshal(data, &ex); err != nil {
		panic(err)
	}
	j.Exclude = ex.Exclude
	emapData, err := os.ReadFile(os.Args[5])
	if err != nil {
		panic(err)
	}
	if err := json.Unmarshal(emapData, &bind.HydraExportMap); err != nil {
		panic(err)
	}
	src, err := bind.Generate(&j, os.Args[2], os.Args[3])
	if err != nil {
		panic(err)
	}
	out := os.Args[4] + string(os.PathSeparator)
	for name, content := range map[string][]byte{"Libbox.kt": src.Kotlin, "libbox_jni.c": src.JNI, "libbox.go": src.Go} {
		if err := os.WriteFile(out+name, content, 0o644); err != nil {
			panic(err)
		}
	}
	fmt.Println("generated OK")
}
