//go:build ignore

// Hydra Android FFI: го-хелпер для сборки 4 ABI libbox.so через
// scripts/sing-ffi-hydra/internal/native.Dist.Compile.
package main

import (
	"context"
	"encoding/json"
	"fmt"
	"os"

	"github.com/sagernet/sing-ffi/internal/bind"
	"github.com/sagernet/sing-ffi/internal/native"
	"github.com/sagernet/sing-ffi/internal/project"
)

func main() {
	var j project.Job
	j.Name = "Libbox"
	j.Platform.Type = "android"
	j.Dir = os.Args[1]
	goSrc, err := os.ReadFile(os.Args[3])
	if err != nil {
		panic(err)
	}
	jniSrc, err := os.ReadFile(os.Args[4])
	if err != nil {
		panic(err)
	}
	var d native.Dist
	if err := json.Unmarshal([]byte(os.Args[5]), &d); err != nil {
		panic(err)
	}
	d.Sources = &bind.Sources{Go: goSrc, JNI: jniSrc}
	if err := d.Compile(context.Background(), &j, os.Args[6], "2"); err != nil {
		panic(err)
	}
	fmt.Println("compiled OK", os.Args[6])
}
