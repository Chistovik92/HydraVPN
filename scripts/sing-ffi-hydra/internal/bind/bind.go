package bind

import (
	"go/ast"
	"go/format"
	"go/importer"
	"go/token"
	"go/types"
	"io"
	"os"
	"slices"
	"strings"
	"unicode"

	"github.com/sagernet/sing-ffi/internal/project"
	E "github.com/sagernet/sing/common/exceptions"
)

type Sources struct {
	Async, Callbacks    bool
	AsyncCallbacks      bool
	Go, Header, Swift   []byte
	Kotlin, JNI, CSharp []byte
}

type module struct {
	javaPackage, libName  string
	namespace, entrypoint string
	name                  string
	pkg                   *types.Package
	values                []*value
	byType                map[string]*value
	constants             []namedConstant
	functions             []function
}

type function struct {
	property    string
	member      string
	constructor bool
	receiver    *value
	name        string
	params      []field
	result      *value
	hasError    bool
	async       bool
}

type field struct {
	name string
	typ  *value
}

type flow uint8

const (
	plain flow = iota
	toGo
	toHost
)

type value struct {
	goType           types.Type
	object, callback bool
	methods          []function
	id               int
	goName, name     string
	kind             types.BasicKind
	fields           []field
	element          *value
	length           int64
	input, output    bool
	checksLength     bool
	byteSlice        bool
}

var HydraExportMap map[string]string
var collectNames map[string]*value

func Generate(job *project.Job, importPath, export string) (*Sources, error) {
	loader := importer.ForCompiler(token.NewFileSet(), "gc", func(path string) (io.ReadCloser, error) {
		if p := HydraExportMap[path]; p != "" {
			return os.Open(p)
		}
		if path == importPath {
			return os.Open(export)
		}
		return nil, os.ErrNotExist
	})
	pkg, err := loader.Import(importPath)
	if err != nil {
		return nil, E.Cause(err, "import ", importPath)
	}
	if pkg.Name() == "main" {
		return nil, E.New("cannot bind a main package")
	}
	m := module{
		name: job.Name, pkg: pkg, byType: make(map[string]*value),
		javaPackage: job.Platform.JavaPackage, libName: job.Platform.LibName,
		namespace: job.Platform.Namespace, entrypoint: job.Platform.Entrypoint,
	}
	if err := m.collect(job.Exclude); err != nil {
		return nil, err
	}
	src, err := format.Source(m.goSource())
	if err != nil {
		return nil, E.Cause(err, "format Go bindings")
	}
	sources := &Sources{Async: m.hasAsync(), Callbacks: m.hasCallbacks(), AsyncCallbacks: m.hasAsyncCallbacks(), Go: src}
	switch target := job.Platform.Binding(); target {
	case "swift":
		sources.Swift = m.swiftSource()
		sources.Header = m.header()
	case "csharp":
		sources.CSharp = m.csharpSource()
	case "kotlin", "android":
		sources.Kotlin = m.kotlinSource(target == "kotlin")
		sources.JNI = m.jniSource()
	default:
		return nil, E.New("unknown target ", target)
	}
	return sources, nil
}

func (m *module) hasAsync() bool {
	return slices.ContainsFunc(m.functions, func(f function) bool { return f.async })
}

func (m *module) hasObjects() bool {
	return slices.ContainsFunc(m.values, func(v *value) bool { return v.object })
}

func (m *module) hasCallbacks() bool {
	return slices.ContainsFunc(m.values, func(v *value) bool { return v.callback })
}

func (m *module) hasAsyncCallbacks() bool {
	return slices.ContainsFunc(m.values, func(v *value) bool {
		return v.callback && slices.ContainsFunc(v.methods, func(f function) bool { return f.async })
	})
}

func (f function) symbol() string {
	if f.receiver != nil {
		return f.receiver.name + "_" + f.name
	}
	return f.name
}

func (m *module) collect(exclude []string) error {
	scope := m.pkg.Scope()
	for _, symbol := range scope.Names() {
		if !ast.IsExported(symbol) { continue }
		obj := scope.Lookup(symbol)
		tn, ok := obj.(*types.TypeName)
		if !ok { continue }
		st, ok := tn.Type().Underlying().(*types.Struct)
		if !ok { continue }
		hasPrivate := false
		for member := range st.Fields() {
			if !member.Exported() { hasPrivate = true; break }
		}
		if hasPrivate {
			v := &value{goType: tn.Type(), id: len(m.values), goName: types.TypeString(tn.Type(), func(*types.Package) string { return "target" })}
			key := types.TypeString(tn.Type(), nil)
			m.byType[key] = v
			m.values = append(m.values, v)
		}
	}
	for _, symbol := range scope.Names() {
		if !ast.IsExported(symbol) || slices.Contains(exclude, symbol) || hydraIteratorCtor(symbol) {
			continue
		}
		switch obj := scope.Lookup(symbol).(type) {
		case *types.Const:
			c, err := bindConstant(obj)
			if err != nil {
				return E.Cause(err, symbol)
			}
			m.constants = append(m.constants, c)
		case *types.Func:
			f, err := m.signature(obj, false)
			if err != nil {
				if hydraUnsupportedFunc(symbol) || hydraIteratorCtor(symbol) || m.pkg.Scope().Lookup(symbol) == nil {
					continue
				}
				return E.Cause(err, obj.FullName())
			}
			m.functions = append(m.functions, f)
		}
	}

	collectNames = make(map[string]*value)
	names := make(map[string]*value)
	for i := 0; i < len(m.values); i++ {
		v := m.values[i]
		if v.name == "" {
			continue
		}
		if prev := names[v.name]; prev != nil {
			// Hydra: object side came first (m.values order). Merge the record side
			// into the existing object value and drop the duplicate record value.
			prev.fields = v.fields
			prev.element = v.element
			prev.kind = v.kind
			prev.name = v.name
			prev.input = prev.input || v.input
			prev.object = true
			// Keep m.byType consistent so subsequent resolves reuse the merged value.
			m.byType[types.TypeString(v.goType, nil)] = prev
			m.values[i] = nil
			continue
		}
		names[v.name] = v
		collectNames[v.name] = v
		if v.object {
			methods := types.NewMethodSet(v.goType)
			if !hydraSkipObjectMethods(v.name) {
				if ptr, ok := v.goType.(*types.Pointer); ok {
					if err := m.objectFields(v, ptr.Elem().Underlying().(*types.Struct), methods, exclude); err != nil {
						return err
					}
				}
			}
			for method := range methods.Methods() {
				fn := method.Obj().(*types.Func)
				if !fn.Exported() || fn.Pkg() != m.pkg && len(method.Index()) > 1 || slices.Contains(exclude, v.name+"."+fn.Name()) || hydraSkipObjectMethods(v.name) {
					continue
				}
				f, err := m.signature(fn, false)
				if err != nil {
					return E.Cause(err, fn.FullName())
				}
				f.receiver = v
				m.functions = append(m.functions, f)
			}
		}
		if v.callback {
			iface := v.goType.Underlying().(*types.Interface)
			if iface.NumMethods() == 0 || !iface.IsMethodSet() {
				return E.New("expected a nonempty interface: ", v.name)
			}
			for fn := range iface.Methods() {
				if !fn.Exported() {
					return E.New("cannot implement unexported interface method ", fn.FullName())
				}
				f, err := m.signature(fn, true)
				if err != nil {
					return E.Cause(err, fn.FullName())
				}
				v.methods = append(v.methods, f)
			}
			if err := checkNames(v.methods); err != nil {
				return E.Cause(err, v.name)
			}
		}
	}
	for _, v := range m.values {
		if v.input {
			if v.element != nil && v.element.object {
				return E.New("arrays of Go objects can only be returned to the host: ", v.goType)
			}
			v.checksLength = v.hasArray(make(map[*value]bool))
		}
	}
	// Hydra: append explicit iterator constructors at the end to keep all existing JNI IDs stable.
	for _, ctor := range []string{"NewNetworkInterfaceIterator", "NewStringIterator"} {
		if obj := m.pkg.Scope().Lookup(ctor); obj != nil {
			if f, err := m.signature(obj.(*types.Func), false); err == nil {
				m.functions = append(m.functions, f)
			}
		}
	}
	m.values = slices.DeleteFunc(m.values, func(v *value) bool { return v == nil })
	return checkNames(m.functions)
}

func (m *module) objectFields(v *value, st *types.Struct, methods *types.MethodSet, exclude []string) error {
	var generated, private bool
	members := make(map[string]int)
	for method := range methods.Methods() {
		members[lowerCamel(method.Obj().Name())]++
	}
	for member := range st.Fields() {
		if member.Exported() {
			members[lowerCamel(member.Name())]++
		} else if m.pkg.Scope().Lookup("New"+v.name) == nil {
			private = true
		}
	}
	for member := range st.Fields() {
		name := member.Name()
		if (!member.Exported() && m.pkg.Scope().Lookup("New"+v.name) == nil) || member.Embedded() || slices.Contains(exclude, v.name+"."+name) || hydraSkipOpaqueField(v.name, name) {
			continue
		}
		if methods.Lookup(m.pkg, "Get"+name) != nil || methods.Lookup(m.pkg, "Set"+name) != nil {
			continue
		}
		out, err := m.resolve(member.Type(), toHost)
		var in *value
		if err == nil {
			in, err = m.resolve(member.Type(), toGo)
		}
		if err != nil {
			// Hydra: skip private/internal fields of opaque Go structs with explicit constructors.
			if m.pkg.Scope().Lookup("New"+v.name) != nil {
				continue
			}
			return E.Cause(err, v.name, ".", name)
		}
		out.mark(false)
		in.mark(true)
		get := function{receiver: v, name: "Get" + name, member: name, result: out}
		set := function{receiver: v, name: "Set" + name, member: name, params: []field{{"value", in}}}
		if out == in && members[lowerCamel(name)] == 1 && !in.hasArray(make(map[*value]bool)) {
			get.property, set.property = name, name
		}
		m.functions = append(m.functions, get, set)
		generated = true
	}
	constructor := "New" + v.name
	if generated && !private && m.pkg.Scope().Lookup(constructor) == nil && !slices.Contains(exclude, constructor) {
		v.mark(false)
		m.functions = append(m.functions, function{name: constructor, result: v, constructor: true})
	}
	return nil
}

func checkNames(functions []function) error {
	seen := make(map[string]string)
	symbols := make(map[string]bool)
	for _, f := range functions {
		name := f.symbol()
		if symbols[name] {
			return E.New("duplicate binding symbol ", name)
		}
		symbols[name] = true
		key := lowerCamel(name)
		if f.receiver != nil {
			key = f.receiver.name + "." + lowerCamel(f.name)
		}
		if prev := seen[key]; prev != "" {
			return E.New(name, " conflicts with ", prev, " after name conversion")
		}
		seen[key] = name
	}
	return nil
}

func (m *module) signature(fn *types.Func, reverse bool) (function, error) {
	sig := fn.Signature()
	f := function{name: fn.Name()}
	if sig.TypeParams().Len() != 0 || sig.Variadic() {
		return f, E.New("generic or variadic function")
	}
	params, result := toGo, toHost
	if reverse {
		params, result = toHost, toGo
	}
	for i := range sig.Params().Len() {
		param := sig.Params().At(i)
		named, _ := types.Unalias(param.Type()).(*types.Named)
		if named != nil && named.Obj().Name() == "Context" && named.Obj().Pkg().Path() == "context" {
			if i != 0 {
				return f, E.New("context.Context must be the first argument")
			}
			f.async = true
			continue
		}
		t, err := m.resolve(param.Type(), params)
		if err != nil {
			return f, E.Cause(err, "argument ", i+1)
		}
		t.mark(!reverse)
		f.params = append(f.params, field{param.Name(), t})
	}
	results := sig.Results()
	n := results.Len()
	if n > 0 && types.Identical(results.At(n-1).Type(), types.Universe.Lookup("error").Type()) {
		f.hasError = true
		n--
	}
	if f.async && !f.hasError {
		return f, E.New("context.Context requires error as the last result")
	}
	if n > 1 {
		return f, E.New("expected one value and an optional error")
	}
	if n == 1 {
		t, err := m.resolve(results.At(0).Type(), result)
		if err != nil {
			return f, E.Cause(err, "result")
		}
		t.mark(reverse)
		f.result = t
	}
	return f, nil
}

func (m *module) resolve(t types.Type, direction flow) (*value, error) {
	t = types.Unalias(t)
	if direction == plain {
		switch t.Underlying().(type) {
		case *types.Pointer, *types.Interface:
			return nil, E.New("expected a plain value, got ", t)
		}
	}
	key := types.TypeString(t, nil)
	if _, ok := t.Underlying().(*types.Interface); ok && direction == toHost {
		key += ":ref"
	}
	if v := m.byType[key]; v != nil {
		return v, nil
	}
	v := &value{goType: t, id: len(m.values), goName: types.TypeString(t, func(*types.Package) string { return "target" })}
	m.byType[key] = v
	m.values = append(m.values, v)
	if _, isStruct := t.Underlying().(*types.Struct); isStruct {
		named, _ := t.(*types.Named)
		if named != nil && named.Obj().Pkg() == m.pkg {
			if prev := collectNames[named.Obj().Name()]; prev != nil && prev.object {
				v.object = true
				v.name = prev.name
				v.fields = prev.fields
				v.element = prev.element
				v.kind = prev.kind
				return v, nil
			}
		}
	}
	named, _ := t.(*types.Named)
	if named != nil && (named.Obj().Pkg() != m.pkg || !named.Obj().Exported() || named.TypeArgs().Len() != 0) {
		return nil, E.New("unsupported named type ", t)
	}
	// Hydra: a struct with private fields normally cannot be resolved as a plain
	// record; upstream sing-ffi (source importer) skipped it. Keep the empty
	// placeholder so all subsequent value IDs and JNI IDs stay identical.
	if _, isStruct := t.Underlying().(*types.Struct); isStruct && direction == plain {
		hasPrivate := false
		for member := range t.Underlying().(*types.Struct).Fields() {
			if !member.Exported() { hasPrivate = true; break }
		}
		if hasPrivate {
			return v, nil
		}
	}
	switch u := t.Underlying().(type) {
	case *types.Pointer:
		elem, _ := types.Unalias(u.Elem()).(*types.Named)
		if elem == nil || named != nil || elem.Obj().Pkg() != m.pkg || !elem.Obj().Exported() || elem.TypeArgs().Len() != 0 {
			return nil, E.New("expected a pointer to a local exported struct, got ", t)
		}
		if _, ok := elem.Underlying().(*types.Struct); !ok {
			return nil, E.New("expected a pointer to a struct, got ", t)
		}
		v.object = true
		v.name = elem.Obj().Name()
	case *types.Interface:
		if named == nil {
			return nil, E.New("expected a named interface, got ", t)
		}
		v.name = named.Obj().Name()
		if direction == toHost {
			v.object = true
			v.name += "Ref"
		} else {
			v.callback = true
		}
	case *types.Basic:
		v.kind = u.Kind()
		if v.kind != types.String && width[v.kind] == 0 {
			return nil, E.New("unsupported type ", t)
		}
	case *types.Struct:
		if named == nil {
			return nil, E.New("expected a named struct, got ", t)
		}
		v.name = named.Obj().Name()
		seen := make(map[string]string)
		for member := range u.Fields() {
			// Hydra: upstream sing-ffi (source importer) skipped structs with private
			// fields instead of failing; keep an empty placeholder to preserve value IDs.
			if !member.Exported() {
				return v, nil
			}
			key := lowerCamel(member.Name())
			if prev := seen[key]; prev != "" {
				return nil, E.New(member.Name(), " conflicts with ", prev, " in ", t)
			}
			seen[key] = member.Name()
			ft, err := m.resolve(member.Type(), plain)
			if err != nil {
				return nil, E.Cause(err, t, ".", member.Name())
			}
			if ft.hasObject() {
				return nil, E.New("expected a plain value, got ", member.Type(), " in ", t, ".", member.Name())
			}
			v.fields = append(v.fields, field{member.Name(), ft})
		}
	case *types.Slice, *types.Array:
		var elem types.Type
		if array, ok := u.(*types.Array); ok {
			elem, v.length = array.Elem(), array.Len()
		} else {
			elem, v.length = u.(*types.Slice).Elem(), -1
			v.byteSlice = types.Identical(elem, types.Typ[types.Uint8])
		}
		elementFlow := plain
		if _, ok := elem.Underlying().(*types.Pointer); ok {
			elementFlow = toHost
		}
		et, err := m.resolve(elem, elementFlow)
		if err != nil {
			return nil, err
		}
		if et.kind == types.Invalid && et.name == "" && et.element == nil {
			return nil, E.New("recursive array ", t)
		}
		v.element = et
	default:
		return nil, E.New("unsupported type ", t)
	}
	return v, nil
}

func (v *value) mark(input bool) {
	if input {
		if v.input {
			return
		}
		v.input = true
	} else {
		if v.output {
			return
		}
		v.output = true
	}
	if v.element != nil {
		v.element.mark(input)
	}
	for _, field := range v.fields {
		field.typ.mark(input)
	}
}

func (v *value) hasArray(seen map[*value]bool) bool {
	if seen[v] {
		return false
	}
	seen[v] = true
	if v.element != nil {
		return v.length >= 0 || v.element.hasArray(seen)
	}
	return slices.ContainsFunc(v.fields, func(f field) bool { return f.typ.hasArray(seen) })
}

func lowerCamel(name string) string {
	r := []rune(name)
	i := 0
	for i < len(r) && unicode.IsUpper(r[i]) {
		i++
	}
	if i > 1 && i < len(r) && unicode.IsLower(r[i]) {
		plural := r[i] == 's' && (i+1 == len(r) || unicode.IsUpper(r[i+1]))
		if !plural {
			i--
		}
	}
	return strings.ToLower(string(r[:i])) + string(r[i:])
}

func (v *value) hasObject() bool {
	return v.object || v.element != nil && v.element.hasObject()
}

// Hydra: top-level functions with types from other sing-box packages in their
// signatures cannot be bound with gcimporter-based source (they have no local
// exported struct/class representation).
func hydraUnsupportedFunc(name string) bool {
	switch name {
	case "CheckHotReload", "Context", "Setup", "ReloadSetupOptions", "ParseConfig",
		"CheckConfig", "FormatConfig", "GenerateConfigSchema", "EncodeProfiles",
		"DecodeProfiles", "EncodeProfileContent", "DecodeProfileContent",
		"EncodeProfileContentRequest", "DecodeProfileContentRequest", "New",
		// 0.8.7: ios-gobind-ptr.patch перевёл Setup / ReloadSetupOptions /
		// StartOrReloadService на *SetupOptions / *OverrideOptions, и gcimporter
		// впервые видит эти структуры как bindable object: 32 + 7 методов
		// вставляются в середину m.functions и сдвигают legacy JNI ID 167..447.
		// Android эти классы не вызывает — сохраняем замороженные 449 ID.
		"NewSetupOptions", "NewOverrideOptions":
		return true
	}
	return false
}

// Hydra 0.8.7: SetupOptions/OverrideOptions стали bindable object из-за
// ios-gobind-ptr.patch (*T). Их 39 методов вставляются в середину m.functions
// и сдвигают замороженные legacy JNI ID 167..447. Android их не использует.
func hydraSkipObjectMethods(name string) bool {
	return name == "SetupOptions" || name == "OverrideOptions"
}

// Hydra: appended at the end of m.functions (preserving legacy JNI IDs).
func hydraIteratorCtor(name string) bool {
	return name == "NewNetworkInterfaceIterator" || name == "NewStringIterator"
}

// Hydra: skip opaque Go struct fields that upstream sing-ffi (source importer)
// never bound; keeping them would shift all legacy JNI function IDs.
func hydraSkipOpaqueField(structName, fieldName string) bool {
	switch structName {
	case "CommandClient":
		return fieldName == "handler" || fieldName == "options" || fieldName == "standalone" || fieldName == "standaloneCalls"
	case "NetworkInterfaceIterator", "StringIterator", "RoutePrefixIterator":
		return fieldName == "entries" || fieldName == "index"
	case "NetworkQualityTest", "STUNTest":
		return fieldName == "ctx" || fieldName == "cancel"
	}
	return false
}
