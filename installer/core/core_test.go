package core

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"testing/fstest"
	"time"
)

const fabricProfile = `{"id":"fabric-loader-0.20.1-26.2","inheritsFrom":"26.2","mainClass":"x","libraries":[]}`

// A launcher file with the things we must not disturb: other profiles,
// unknown top-level fields, and numbers that would not survive a float64.
const launcherJSON = `{
  "profiles": {
    "abc123": {"name": "My Fabric", "type": "custom", "lastVersionId": "fabric-loader-0.20.1-26.2"},
    "latest": {"name": "", "type": "latest-release", "lastVersionId": "latest-release", "javaArgs": "-Xmx4G <fast>"}
  },
  "settings": {"crashAssistance": true, "bigNumber": 12345678901234567890},
  "version": 3
}`

func testPayload(t *testing.T) *Payload {
	t.Helper()
	p, err := LoadPayload(fstest.MapFS{
		"manifest.json": {Data: []byte(`{"modVersion":"0.1.0","minecraftVersion":"26.2","loaderVersion":"0.20.1",
			"fabricApiVersion":"0.161.0+26.2","modJar":"donutclient-0.1.0.jar","fabricApiJar":"fabric-api-0.161.0+26.2.jar",
			"fabricProfile":"fabric-profile.json","profileIcon":"profile-icon.png"}`)},
		"donutclient-0.1.0.jar":       {Data: []byte("PK-mod")},
		"fabric-api-0.161.0+26.2.jar": {Data: []byte("PK-api")},
		"fabric-profile.json":         {Data: []byte(fabricProfile)},
		"profile-icon.png":            {Data: []byte("png")},
	})
	if err != nil {
		t.Fatal(err)
	}
	return p
}

func newMinecraftDir(t *testing.T) string {
	t.Helper()
	mc := filepath.Join(t.TempDir(), ".minecraft")
	must(t, os.MkdirAll(mc, 0o755))
	must(t, os.WriteFile(filepath.Join(mc, "launcher_profiles.json"), []byte(launcherJSON), 0o644))
	return mc
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func readProfiles(t *testing.T, file string) (root map[string]any, profiles map[string]any) {
	t.Helper()
	raw, err := os.ReadFile(file)
	must(t, err)
	must(t, json.Unmarshal(raw, &root))
	return root, root["profiles"].(map[string]any)
}

func fixedNow() time.Time { return time.Date(2026, 12, 4, 13, 5, 9, 120e6, time.UTC) }

func TestInstallSeparate(t *testing.T) {
	mc := newMinecraftDir(t)
	must(t, os.WriteFile(filepath.Join(mc, "options.txt"), []byte("fov:0.5"), 0o644))
	var steps []float64
	res, err := Install(testPayload(t), Options{MinecraftDir: mc, Separate: true, Now: fixedNow,
		Progress: func(f float64, _ string) { steps = append(steps, f) }})
	must(t, err)

	gameDir := filepath.Join(mc, "donutclient")
	for file, want := range map[string]string{
		filepath.Join(gameDir, "mods", "donutclient-0.1.0.jar"):                                      "PK-mod",
		filepath.Join(gameDir, "mods", "fabric-api-0.161.0+26.2.jar"):                                "PK-api",
		filepath.Join(mc, "versions", "fabric-loader-0.20.1-26.2", "fabric-loader-0.20.1-26.2.json"): fabricProfile,
		filepath.Join(mc, "versions", "fabric-loader-0.20.1-26.2", "fabric-loader-0.20.1-26.2.jar"):  "",
		filepath.Join(gameDir, "options.txt"):                                                        "fov:0.5",
	} {
		got, err := os.ReadFile(file)
		if err != nil || string(got) != want {
			t.Errorf("%s = %q, %v; want %q", file, got, err, want)
		}
	}
	if res.GameDir != gameDir || len(res.Launchers) != 1 || len(res.Warnings) != 0 {
		t.Errorf("unexpected result: %+v", res)
	}
	if len(steps) == 0 || steps[len(steps)-1] != 1 {
		t.Errorf("progress should end at 1, got %v", steps)
	}

	root, profiles := readProfiles(t, filepath.Join(mc, "launcher_profiles.json"))
	entry := profiles[ProfileKey].(map[string]any)
	for k, want := range map[string]any{
		"name": "Donut Client", "type": "custom", "lastVersionId": "fabric-loader-0.20.1-26.2",
		"gameDir": gameDir, "created": "2026-12-04T13:05:09.120Z", "lastUsed": "2026-12-04T13:05:09.120Z",
		"icon": "data:image/png;base64,cG5n",
	} {
		if entry[k] != want {
			t.Errorf("profile[%q] = %v, want %v", k, entry[k], want)
		}
	}
	if len(profiles) != 3 || profiles["latest"].(map[string]any)["javaArgs"] != "-Xmx4G <fast>" {
		t.Errorf("other profiles were disturbed: %v", profiles)
	}
	if root["version"] != float64(3) {
		t.Errorf("top-level fields were disturbed: %v", root)
	}
	raw, _ := os.ReadFile(filepath.Join(mc, "launcher_profiles.json"))
	if !strings.Contains(string(raw), "12345678901234567890") || !strings.Contains(string(raw), "<fast>") {
		t.Errorf("numbers or strings were not preserved verbatim:\n%s", raw)
	}
	backup, _ := os.ReadFile(filepath.Join(mc, "launcher_profiles.json.donutclient.bak"))
	if string(backup) != launcherJSON {
		t.Errorf("backup should be the original file")
	}

	st := ReadState(mc)
	if st == nil || st.ModVersion != "0.1.0" || !st.Separate || st.VersionPreexisting || len(st.Files) != 2 ||
		st.Files[0] != "donutclient/mods/donutclient-0.1.0.jar" {
		t.Errorf("unexpected state: %+v", st)
	}
}

func TestReinstallKeepsUserProfileTweaksAndSwitchesFolder(t *testing.T) {
	mc := newMinecraftDir(t)
	p := testPayload(t)
	_, err := Install(p, Options{MinecraftDir: mc, Separate: true, Now: fixedNow})
	must(t, err)

	// The player customises the profile in the launcher and has an old build
	// plus an unrelated mod sitting in the shared mods folder.
	file := filepath.Join(mc, "launcher_profiles.json")
	must(t, editLauncherProfiles(file, func(profiles map[string]any) {
		profiles[ProfileKey].(map[string]any)["javaArgs"] = "-Xmx6G"
	}))
	shared := filepath.Join(mc, "mods")
	must(t, os.MkdirAll(shared, 0o755))
	for _, name := range []string{"donutclient-0.0.9.jar", "sodium.jar", "fabric-api-0.150.0+26.1.jar"} {
		must(t, os.WriteFile(filepath.Join(shared, name), []byte("PK"), 0o644))
	}

	later := func() time.Time { return fixedNow().Add(time.Hour) }
	res, err := Install(p, Options{MinecraftDir: mc, Separate: false, Now: later})
	must(t, err)

	_, profiles := readProfiles(t, file)
	entry := profiles[ProfileKey].(map[string]any)
	if entry["javaArgs"] != "-Xmx6G" || entry["created"] != "2026-12-04T13:05:09.120Z" ||
		entry["lastUsed"] != "2026-12-04T14:05:09.120Z" {
		t.Errorf("reinstall should keep tweaks and creation time: %v", entry)
	}
	if _, has := entry["gameDir"]; has {
		t.Errorf("shared install must not set gameDir: %v", entry)
	}
	names := dirNames(t, shared)
	if strings.Join(names, " ") != "donutclient-0.1.0.jar fabric-api-0.150.0+26.1.jar fabric-api-0.161.0+26.2.jar sodium.jar" {
		t.Errorf("shared mods folder = %v", names)
	}
	if len(res.Warnings) != 1 || !strings.Contains(res.Warnings[0], "fabric-api-0.150.0+26.1.jar") {
		t.Errorf("expected a duplicate Fabric API warning, got %v", res.Warnings)
	}
	if left := dirNames(t, filepath.Join(mc, "donutclient", "mods")); len(left) != 0 {
		t.Errorf("old separate mods should be cleaned up, found %v", left)
	}
}

func TestUninstall(t *testing.T) {
	mc := newMinecraftDir(t)
	// Drop the other profile that uses the same Fabric version so ours is the only user.
	file := filepath.Join(mc, "launcher_profiles.json")
	must(t, editLauncherProfiles(file, func(profiles map[string]any) { delete(profiles, "abc123") }))

	_, err := Install(testPayload(t), Options{MinecraftDir: mc, Separate: true})
	must(t, err)
	world := filepath.Join(mc, "donutclient", "saves", "My World")
	must(t, os.MkdirAll(world, 0o755))

	res, err := Uninstall(mc)
	must(t, err)
	if res.KeptGameDir != filepath.Join(mc, "donutclient") || !exists(world) {
		t.Errorf("worlds must survive an uninstall: %+v", res)
	}
	for _, gone := range []string{
		filepath.Join(mc, "donutclient", "mods"),
		filepath.Join(mc, "versions", "fabric-loader-0.20.1-26.2"),
		filepath.Join(mc, StateFile),
	} {
		if exists(gone) {
			t.Errorf("%s should have been removed", gone)
		}
	}
	_, profiles := readProfiles(t, file)
	if _, has := profiles[ProfileKey]; has || len(profiles) != 1 {
		t.Errorf("profile should be gone and others kept: %v", profiles)
	}
	if _, err := Uninstall(mc); !errors.Is(err, ErrNotInstalled) {
		t.Errorf("second uninstall = %v, want ErrNotInstalled", err)
	}
}

func TestUninstallKeepsFabricVersionOthersUse(t *testing.T) {
	// Case 1: another launcher profile points at the same Fabric version.
	mc := newMinecraftDir(t)
	_, err := Install(testPayload(t), Options{MinecraftDir: mc})
	must(t, err)
	_, err = Uninstall(mc)
	must(t, err)
	versionJSON := filepath.Join(mc, "versions", "fabric-loader-0.20.1-26.2", "fabric-loader-0.20.1-26.2.json")
	if !exists(versionJSON) {
		t.Errorf("Fabric version used by another profile was removed")
	}
	if exists(filepath.Join(mc, "mods", "donutclient-0.1.0.jar")) {
		t.Errorf("mod jar should be removed from the shared mods folder")
	}

	// Case 2: the version was installed before we came along.
	mc = newMinecraftDir(t)
	file := filepath.Join(mc, "launcher_profiles.json")
	must(t, editLauncherProfiles(file, func(profiles map[string]any) { delete(profiles, "abc123") }))
	versionJSON = filepath.Join(mc, "versions", "fabric-loader-0.20.1-26.2", "fabric-loader-0.20.1-26.2.json")
	must(t, os.MkdirAll(filepath.Dir(versionJSON), 0o755))
	must(t, os.WriteFile(versionJSON, []byte("{}"), 0o644))
	p := testPayload(t)
	for range 2 { // a reinstall must not forget that it was pre-existing
		_, err = Install(p, Options{MinecraftDir: mc})
		must(t, err)
	}
	_, err = Uninstall(mc)
	must(t, err)
	if !exists(versionJSON) {
		t.Errorf("pre-existing Fabric version was removed")
	}
}

func TestInstallRefusesBadFolders(t *testing.T) {
	p := testPayload(t)
	if _, err := Install(p, Options{MinecraftDir: filepath.Join(t.TempDir(), "nope")}); !errors.Is(err, ErrNoMinecraftDir) {
		t.Errorf("missing folder: got %v", err)
	}
	empty := t.TempDir()
	if _, err := Install(p, Options{MinecraftDir: empty}); !errors.Is(err, ErrNoLauncher) {
		t.Errorf("folder without launcher: got %v", err)
	}
	if names := dirNames(t, empty); len(names) != 0 {
		t.Errorf("nothing should be written to a non-Minecraft folder, found %v", names)
	}

	mc := newMinecraftDir(t)
	file := filepath.Join(mc, "launcher_profiles.json")
	must(t, os.WriteFile(file, []byte(`{"profiles": [`), 0o644))
	if _, err := Install(p, Options{MinecraftDir: mc}); err == nil || !strings.Contains(err.Error(), "damaged") {
		t.Errorf("damaged launcher file: got %v", err)
	}
	if raw, _ := os.ReadFile(file); string(raw) != `{"profiles": [` {
		t.Errorf("damaged launcher file must be left untouched, got %q", raw)
	}
}

func TestBothLauncherFlavoursAreUpdated(t *testing.T) {
	mc := newMinecraftDir(t)
	store := filepath.Join(mc, "launcher_profiles_microsoft_store.json")
	must(t, os.WriteFile(store, []byte("\xef\xbb\xbf{}"), 0o644)) // BOM and no profiles yet
	res, err := Install(testPayload(t), Options{MinecraftDir: mc})
	must(t, err)
	if len(res.Launchers) != 2 {
		t.Fatalf("expected both launcher files, got %v", res.Launchers)
	}
	_, profiles := readProfiles(t, store)
	if profiles[ProfileKey] == nil {
		t.Errorf("Microsoft Store launcher was not updated")
	}
}

func TestTamperedStateCannotDeleteOutsideFiles(t *testing.T) {
	mc := newMinecraftDir(t)
	_, err := Install(testPayload(t), Options{MinecraftDir: mc})
	must(t, err)
	outside := filepath.Join(filepath.Dir(mc), "precious.jar")
	inside := filepath.Join(mc, "options.txt")
	must(t, os.WriteFile(outside, []byte("x"), 0o644))
	must(t, os.WriteFile(inside, []byte("x"), 0o644))

	st := ReadState(mc)
	st.Files = append(st.Files, "../precious.jar", "options.txt", outside)
	st.VersionID = "../.."
	raw, _ := json.Marshal(st)
	must(t, os.WriteFile(filepath.Join(mc, StateFile), raw, 0o644))

	_, err = Uninstall(mc)
	must(t, err)
	if !exists(outside) || !exists(inside) || !exists(mc) {
		t.Errorf("uninstall followed a tampered state file")
	}
}

func TestLoadPayloadRejectsBadBundles(t *testing.T) {
	base := func() fstest.MapFS {
		return fstest.MapFS{
			"manifest.json": {Data: []byte(`{"minecraftVersion":"26.2","modJar":"m.jar","fabricApiJar":"a.jar",
				"fabricProfile":"f.json","profileIcon":"i.png"}`)},
			"m.jar": {Data: []byte("PK")}, "a.jar": {Data: []byte("PK")},
			"f.json": {Data: []byte(fabricProfile)}, "i.png": {Data: []byte("x")},
		}
	}
	if _, err := LoadPayload(base()); err != nil {
		t.Fatalf("valid payload rejected: %v", err)
	}
	cases := map[string]func(fstest.MapFS){
		"missing manifest":   func(f fstest.MapFS) { delete(f, "manifest.json") },
		"missing jar":        func(f fstest.MapFS) { delete(f, "a.jar") },
		"not a jar":          func(f fstest.MapFS) { f["m.jar"].Data = []byte("<html>") },
		"wrong mc version":   func(f fstest.MapFS) { f["f.json"].Data = []byte(`{"id":"x","inheritsFrom":"1.21"}`) },
		"path in profile id": func(f fstest.MapFS) { f["f.json"].Data = []byte(`{"id":"../x","inheritsFrom":"26.2"}`) },
	}
	for name, breakIt := range cases {
		f := base()
		breakIt(f)
		if _, err := LoadPayload(f); err == nil {
			t.Errorf("%s: expected an error", name)
		}
	}
}

func dirNames(t *testing.T, dir string) []string {
	t.Helper()
	entries, err := os.ReadDir(dir)
	if err != nil && !errors.Is(err, os.ErrNotExist) {
		t.Fatal(err)
	}
	var names []string
	for _, e := range entries {
		names = append(names, e.Name())
	}
	return names
}
