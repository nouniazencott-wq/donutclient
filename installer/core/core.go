// Package core holds the installer's logic: everything that touches the
// Minecraft folder. It has no UI and no Windows-specific code so it can be
// unit-tested anywhere.
//
// Installing means four things, all offline:
//
//  1. Write the Fabric Loader version JSON into <mc>/versions (exactly what
//     the official Fabric installer does).
//  2. Copy the Donut Client and Fabric API jars into a mods folder.
//  3. Add a "Donut Client" entry to the Minecraft Launcher's profile list.
//  4. Record what was installed so it can be updated or removed cleanly.
package core

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"time"
)

const (
	// ProfileKey is our entry's key in the launcher's "profiles" object.
	ProfileKey = "donut-client"
	// ProfileName is what the user sees in the launcher.
	ProfileName = "Donut Client"
	// StateFile records the last install; it lives in the Minecraft folder.
	StateFile = "donutclient-installer.json"
	// SeparateDirName is the dedicated game folder inside the Minecraft folder.
	SeparateDirName = "donutclient"
)

// The launcher keeps its profile list in one of these, depending on whether
// it came from minecraft.net or the Microsoft Store. Both can exist.
var launcherProfileFiles = []string{
	"launcher_profiles.json",
	"launcher_profiles_microsoft_store.json",
}

var (
	// ErrNoMinecraftDir means the chosen folder doesn't exist.
	ErrNoMinecraftDir = errors.New("the Minecraft folder does not exist")
	// ErrNoLauncher means the folder has no launcher profile list, i.e. the
	// Minecraft Launcher has never been run against it.
	ErrNoLauncher = errors.New("no Minecraft Launcher profiles found in this folder")
	// ErrNotInstalled is returned by Uninstall when there is nothing to remove.
	ErrNotInstalled = errors.New("Donut Client is not installed in this folder")
)

// Manifest describes the files bundled into the installer. build.sh writes
// it as payload/manifest.json.
type Manifest struct {
	ModVersion       string `json:"modVersion"`
	MinecraftVersion string `json:"minecraftVersion"`
	LoaderVersion    string `json:"loaderVersion"`
	FabricAPIVersion string `json:"fabricApiVersion"`
	ModJar           string `json:"modJar"`
	FabricAPIJar     string `json:"fabricApiJar"`
	FabricProfile    string `json:"fabricProfile"`
	ProfileIcon      string `json:"profileIcon"`
}

// Payload is the manifest plus the bundled file contents.
type Payload struct {
	Manifest
	ModJarData        []byte
	FabricAPIJarData  []byte
	FabricProfileData []byte
	ProfileIconData   []byte
	// VersionID is the launcher version name, e.g. "fabric-loader-0.20.1-26.2".
	VersionID string
}

// LoadPayload reads and sanity-checks the bundled files.
func LoadPayload(fsys fs.FS) (*Payload, error) {
	raw, err := fs.ReadFile(fsys, "manifest.json")
	if err != nil {
		return nil, fmt.Errorf("installer payload is missing (was this built with installer/build.sh?): %w", err)
	}
	p := &Payload{}
	if err := json.Unmarshal(raw, &p.Manifest); err != nil {
		return nil, fmt.Errorf("payload manifest: %w", err)
	}
	read := func(name string, dst *[]byte) {
		if err != nil {
			return
		}
		if name == "" || path.Base(name) != name {
			err = fmt.Errorf("payload manifest has a bad file name %q", name)
			return
		}
		*dst, err = fs.ReadFile(fsys, name)
	}
	read(p.ModJar, &p.ModJarData)
	read(p.FabricAPIJar, &p.FabricAPIJarData)
	read(p.FabricProfile, &p.FabricProfileData)
	read(p.ProfileIcon, &p.ProfileIconData)
	if err != nil {
		return nil, fmt.Errorf("payload: %w", err)
	}
	for name, data := range map[string][]byte{p.ModJar: p.ModJarData, p.FabricAPIJar: p.FabricAPIJarData} {
		if !bytes.HasPrefix(data, []byte("PK")) {
			return nil, fmt.Errorf("payload: %s is not a jar file", name)
		}
	}
	var profile struct {
		ID           string `json:"id"`
		InheritsFrom string `json:"inheritsFrom"`
	}
	if err := json.Unmarshal(p.FabricProfileData, &profile); err != nil {
		return nil, fmt.Errorf("payload: Fabric profile: %w", err)
	}
	if profile.ID == "" || !filepath.IsLocal(profile.ID) || strings.ContainsAny(profile.ID, `/\`) {
		return nil, fmt.Errorf("payload: Fabric profile has a bad id %q", profile.ID)
	}
	if profile.InheritsFrom != p.MinecraftVersion {
		return nil, fmt.Errorf("payload: Fabric profile is for Minecraft %q, expected %q", profile.InheritsFrom, p.MinecraftVersion)
	}
	p.VersionID = profile.ID
	return p, nil
}

// State is what StateFile stores about the current install.
type State struct {
	ModVersion       string `json:"modVersion"`
	MinecraftVersion string `json:"minecraftVersion"`
	VersionID        string `json:"versionId"`
	// VersionPreexisting is true when the Fabric version was already there
	// before we installed, so uninstalling must leave it alone.
	VersionPreexisting bool `json:"versionPreexisting"`
	// Separate is true when the mod lives in its own game folder.
	Separate bool `json:"separate"`
	// Files are the jars we wrote, relative to the Minecraft folder, with
	// forward slashes.
	Files       []string `json:"files"`
	InstalledAt string   `json:"installedAt"`
}

// Options controls an install.
type Options struct {
	// MinecraftDir is the launcher's data folder (usually %APPDATA%\.minecraft).
	MinecraftDir string
	// Separate keeps the mod in <MinecraftDir>/donutclient with its own mods
	// folder, so it can't clash with mods for other Minecraft versions.
	Separate bool
	// Progress, if set, is called as the install advances (fraction 0..1).
	Progress func(fraction float64, step string)
	// Now overrides the clock in tests.
	Now func() time.Time
}

// Result describes a finished install.
type Result struct {
	VersionID string
	GameDir   string
	ModsDir   string
	// Launchers are the profile files that now contain the Donut Client entry.
	Launchers []string
	// Warnings are non-fatal things the user may want to know.
	Warnings []string
}

// DefaultMinecraftDir returns where the Minecraft Launcher keeps its data on
// this operating system.
func DefaultMinecraftDir() string {
	home, _ := os.UserHomeDir()
	switch runtime.GOOS {
	case "windows":
		if appdata := os.Getenv("APPDATA"); appdata != "" {
			return filepath.Join(appdata, ".minecraft")
		}
		return filepath.Join(home, "AppData", "Roaming", ".minecraft")
	case "darwin":
		return filepath.Join(home, "Library", "Application Support", "minecraft")
	default:
		return filepath.Join(home, ".minecraft")
	}
}

// LauncherFiles returns the launcher profile lists present in mcDir.
func LauncherFiles(mcDir string) []string {
	var found []string
	for _, name := range launcherProfileFiles {
		p := filepath.Join(mcDir, name)
		if st, err := os.Stat(p); err == nil && st.Mode().IsRegular() {
			found = append(found, p)
		}
	}
	return found
}

// Check reports whether mcDir looks like a usable Minecraft folder.
func Check(mcDir string) error {
	if st, err := os.Stat(mcDir); err != nil || !st.IsDir() {
		return ErrNoMinecraftDir
	}
	if len(LauncherFiles(mcDir)) == 0 {
		return ErrNoLauncher
	}
	return nil
}

// ReadState returns the recorded install for mcDir, or nil if there is none.
func ReadState(mcDir string) *State {
	raw, err := os.ReadFile(filepath.Join(mcDir, StateFile))
	if err != nil {
		return nil
	}
	var st State
	if json.Unmarshal(raw, &st) != nil || st.VersionID == "" {
		return nil
	}
	return &st
}

// GameDir returns the folder the game runs in for the given choice.
func GameDir(mcDir string, separate bool) string {
	if separate {
		return filepath.Join(mcDir, SeparateDirName)
	}
	return mcDir
}

// Install puts the Fabric version, the mod jars and the launcher profile in
// place. It is safe to run again to repair or update an existing install.
func Install(p *Payload, o Options) (*Result, error) {
	mc := filepath.Clean(o.MinecraftDir)
	if err := Check(mc); err != nil {
		return nil, err
	}
	now := time.Now
	if o.Now != nil {
		now = o.Now
	}
	progress := func(f float64, step string) {
		if o.Progress != nil {
			o.Progress(f, step)
		}
	}
	prev := ReadState(mc)
	res := &Result{VersionID: p.VersionID}

	// 1. Fabric Loader version, the same layout the Fabric installer writes.
	progress(0.05, "Installing Fabric Loader "+p.LoaderVersion)
	versionDir := filepath.Join(mc, "versions", p.VersionID)
	versionJSON := filepath.Join(versionDir, p.VersionID+".json")
	preexisting := exists(versionJSON)
	if prev != nil && prev.VersionID == p.VersionID {
		preexisting = prev.VersionPreexisting
	}
	if err := os.MkdirAll(versionDir, 0o755); err != nil {
		return nil, fmt.Errorf("creating the Fabric version folder: %w", err)
	}
	if err := writeFileAtomic(versionJSON, p.FabricProfileData); err != nil {
		return nil, fmt.Errorf("writing the Fabric version: %w", err)
	}
	// The launcher wants a jar named after the version; an empty one will do.
	if dummy := filepath.Join(versionDir, p.VersionID+".jar"); !exists(dummy) {
		if err := os.WriteFile(dummy, nil, 0o644); err != nil {
			return nil, fmt.Errorf("writing the Fabric version: %w", err)
		}
	}

	// 2. Mods.
	progress(0.3, "Copying Donut Client "+p.ModVersion)
	res.GameDir = GameDir(mc, o.Separate)
	res.ModsDir = filepath.Join(res.GameDir, "mods")
	if err := os.MkdirAll(res.ModsDir, 0o755); err != nil {
		return nil, fmt.Errorf("creating the mods folder: %w", err)
	}
	if prev != nil {
		removeStateFiles(mc, prev) // also cleans up after a folder-mode switch
	}
	if err := removeOldModJars(res.ModsDir); err != nil {
		return nil, err
	}
	jars := []struct {
		name string
		data []byte
	}{{p.ModJar, p.ModJarData}, {p.FabricAPIJar, p.FabricAPIJarData}}
	var files []string
	for _, j := range jars {
		dst := filepath.Join(res.ModsDir, j.name)
		if err := writeFileAtomic(dst, j.data); err != nil {
			return nil, fmt.Errorf("copying %s (is Minecraft still running?): %w", j.name, err)
		}
		rel, _ := filepath.Rel(mc, dst)
		files = append(files, filepath.ToSlash(rel))
	}
	if others := otherFabricAPIJars(res.ModsDir, p.FabricAPIJar); len(others) > 0 {
		res.Warnings = append(res.Warnings, fmt.Sprintf(
			"The mods folder already has another Fabric API (%s). If the game reports duplicate mods, delete it.",
			strings.Join(others, ", ")))
	}

	// 3. A fresh separate folder starts with the player's existing settings
	// and server list, so it doesn't feel like a blank install.
	if o.Separate {
		progress(0.55, "Bringing over your settings")
		for _, name := range []string{"options.txt", "servers.dat"} {
			copyIfMissing(filepath.Join(mc, name), filepath.Join(res.GameDir, name))
		}
	}

	// 4. Launcher profile.
	progress(0.7, "Adding the launcher profile")
	stamp := launcherTime(now())
	for _, file := range LauncherFiles(mc) {
		err := editLauncherProfiles(file, func(profiles map[string]any) {
			entry, _ := profiles[ProfileKey].(map[string]any)
			if entry == nil {
				entry = map[string]any{"created": stamp}
			}
			entry["name"] = ProfileName
			entry["type"] = "custom"
			entry["lastVersionId"] = p.VersionID
			entry["lastUsed"] = stamp // newest first: the launcher preselects it
			if len(p.ProfileIconData) > 0 {
				entry["icon"] = "data:image/png;base64," + base64.StdEncoding.EncodeToString(p.ProfileIconData)
			}
			if o.Separate {
				entry["gameDir"] = res.GameDir
			} else {
				delete(entry, "gameDir")
			}
			profiles[ProfileKey] = entry
		})
		if err != nil {
			return nil, err
		}
		res.Launchers = append(res.Launchers, file)
	}

	// 5. Remember what we did.
	progress(0.9, "Finishing up")
	state := State{
		ModVersion:         p.ModVersion,
		MinecraftVersion:   p.MinecraftVersion,
		VersionID:          p.VersionID,
		VersionPreexisting: preexisting,
		Separate:           o.Separate,
		Files:              files,
		InstalledAt:        now().UTC().Format(time.RFC3339),
	}
	raw, _ := json.MarshalIndent(state, "", "  ")
	if err := writeFileAtomic(filepath.Join(mc, StateFile), raw); err != nil {
		return nil, fmt.Errorf("saving install info: %w", err)
	}
	progress(1, "Done")
	return res, nil
}

// UninstallResult describes what Uninstall left behind.
type UninstallResult struct {
	// KeptGameDir is the separate game folder if it still holds user data
	// (worlds, screenshots, settings); empty otherwise.
	KeptGameDir string
}

// Uninstall removes the mod jars, the launcher profile and — if we were the
// ones who installed it and nothing else uses it — the Fabric version.
// Worlds, screenshots and settings are never deleted.
func Uninstall(mcDir string) (*UninstallResult, error) {
	mc := filepath.Clean(mcDir)
	if st, err := os.Stat(mc); err != nil || !st.IsDir() {
		return nil, ErrNoMinecraftDir
	}
	state := ReadState(mc)

	removedProfile := false
	versionInUse := false
	for _, file := range LauncherFiles(mc) {
		err := editLauncherProfiles(file, func(profiles map[string]any) {
			if _, ok := profiles[ProfileKey]; ok {
				delete(profiles, ProfileKey)
				removedProfile = true
			}
			if state == nil {
				return
			}
			for _, v := range profiles {
				if entry, _ := v.(map[string]any); entry != nil && entry["lastVersionId"] == state.VersionID {
					versionInUse = true
				}
			}
		})
		if err != nil {
			return nil, err
		}
	}
	if state == nil {
		if !removedProfile {
			return nil, ErrNotInstalled
		}
		return &UninstallResult{}, nil
	}

	removeStateFiles(mc, state)
	if !state.VersionPreexisting && !versionInUse && isSafeName(state.VersionID) {
		dir := filepath.Join(mc, "versions", state.VersionID)
		os.Remove(filepath.Join(dir, state.VersionID+".json"))
		os.Remove(filepath.Join(dir, state.VersionID+".jar"))
		os.Remove(dir) // only succeeds if nothing else is in there
	}

	res := &UninstallResult{}
	if state.Separate {
		gameDir := GameDir(mc, true)
		os.Remove(filepath.Join(gameDir, "mods")) // only if empty
		if os.Remove(gameDir) != nil && exists(gameDir) {
			res.KeptGameDir = gameDir
		}
	}
	if err := os.Remove(filepath.Join(mc, StateFile)); err != nil && !errors.Is(err, fs.ErrNotExist) {
		return nil, fmt.Errorf("removing install info: %w", err)
	}
	return res, nil
}

// editLauncherProfiles rewrites one launcher profile list, keeping every
// field we don't know about exactly as it was. The original is saved next to
// it as <name>.donutclient.bak first.
func editLauncherProfiles(file string, edit func(profiles map[string]any)) error {
	name := filepath.Base(file)
	raw, err := os.ReadFile(file)
	if err != nil {
		return fmt.Errorf("reading %s: %w", name, err)
	}
	var root map[string]any
	dec := json.NewDecoder(bytes.NewReader(bytes.TrimPrefix(raw, []byte("\xef\xbb\xbf"))))
	dec.UseNumber() // keep numbers byte-for-byte instead of turning them into floats
	if err := dec.Decode(&root); err != nil || root == nil {
		return fmt.Errorf("%s is damaged, so it was left untouched. Open the Minecraft Launcher once to repair it, then try again", name)
	}
	profiles, ok := root["profiles"].(map[string]any)
	if !ok {
		if root["profiles"] != nil {
			return fmt.Errorf("%s has an unexpected format, so it was left untouched", name)
		}
		profiles = map[string]any{}
		root["profiles"] = profiles
	}

	edit(profiles)

	var out bytes.Buffer
	enc := json.NewEncoder(&out)
	enc.SetEscapeHTML(false)
	enc.SetIndent("", "  ")
	if err := enc.Encode(root); err != nil {
		return fmt.Errorf("updating %s: %w", name, err)
	}
	if err := os.WriteFile(file+".donutclient.bak", raw, 0o644); err != nil {
		return fmt.Errorf("backing up %s: %w", name, err)
	}
	if err := writeFileAtomic(file, out.Bytes()); err != nil {
		return fmt.Errorf("updating %s: %w", name, err)
	}
	return nil
}

// launcherTime formats a timestamp the way the launcher does.
func launcherTime(t time.Time) string {
	return t.UTC().Format("2006-01-02T15:04:05.000Z")
}

var oldModJar = regexp.MustCompile(`^donutclient-\d[^/\\]*\.jar$`)

// removeOldModJars deletes earlier Donut Client builds from a mods folder so
// two versions never load at once.
func removeOldModJars(modsDir string) error {
	entries, err := os.ReadDir(modsDir)
	if err != nil {
		return fmt.Errorf("reading the mods folder: %w", err)
	}
	for _, e := range entries {
		if e.Type().IsRegular() && oldModJar.MatchString(e.Name()) {
			if err := os.Remove(filepath.Join(modsDir, e.Name())); err != nil {
				return fmt.Errorf("replacing %s (is Minecraft still running?): %w", e.Name(), err)
			}
		}
	}
	return nil
}

func otherFabricAPIJars(modsDir, ours string) []string {
	var others []string
	entries, _ := os.ReadDir(modsDir)
	for _, e := range entries {
		n := e.Name()
		if n != ours && strings.HasPrefix(n, "fabric-api-") && strings.HasSuffix(n, ".jar") {
			others = append(others, n)
		}
	}
	return others
}

// removeStateFiles deletes the jars a previous install recorded. The state
// file is user-writable, so paths that would escape the Minecraft folder or
// aren't jars are ignored.
func removeStateFiles(mc string, st *State) {
	for _, rel := range st.Files {
		local := filepath.FromSlash(rel)
		if !filepath.IsLocal(local) || !strings.HasSuffix(local, ".jar") {
			continue
		}
		os.Remove(filepath.Join(mc, local))
	}
}

func isSafeName(name string) bool {
	return name != "" && filepath.IsLocal(name) && !strings.ContainsAny(name, `/\`)
}

func copyIfMissing(src, dst string) {
	if exists(dst) {
		return
	}
	data, err := os.ReadFile(src)
	if err != nil {
		return
	}
	_ = os.WriteFile(dst, data, 0o644)
}

func exists(p string) bool {
	_, err := os.Lstat(p)
	return err == nil
}

// writeFileAtomic writes via a temp file and rename so a crash can't leave a
// half-written file behind.
func writeFileAtomic(dst string, data []byte) error {
	tmp, err := os.CreateTemp(filepath.Dir(dst), ".donut-*.tmp")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	_, werr := tmp.Write(data)
	cerr := tmp.Close()
	if werr == nil {
		werr = cerr
	}
	if werr == nil {
		werr = os.Chmod(tmpName, 0o644)
	}
	if werr == nil {
		werr = os.Rename(tmpName, dst)
	}
	if werr != nil {
		os.Remove(tmpName)
		return werr
	}
	return nil
}
