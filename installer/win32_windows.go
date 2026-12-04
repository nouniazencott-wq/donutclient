//go:build windows

package main

// The handful of Win32 calls the window needs, bound by hand so the exe has
// no dependencies beyond golang.org/x/sys.

import (
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
)

var (
	user32   = windows.NewLazySystemDLL("user32.dll")
	gdi32    = windows.NewLazySystemDLL("gdi32.dll")
	shell32  = windows.NewLazySystemDLL("shell32.dll")
	ole32    = windows.NewLazySystemDLL("ole32.dll")
	dwmapi   = windows.NewLazySystemDLL("dwmapi.dll")
	kernel32 = windows.NewLazySystemDLL("kernel32.dll")

	pRegisterClassExW         = user32.NewProc("RegisterClassExW")
	pCreateWindowExW          = user32.NewProc("CreateWindowExW")
	pDefWindowProcW           = user32.NewProc("DefWindowProcW")
	pDestroyWindow            = user32.NewProc("DestroyWindow")
	pShowWindow               = user32.NewProc("ShowWindow")
	pUpdateWindow             = user32.NewProc("UpdateWindow")
	pGetMessageW              = user32.NewProc("GetMessageW")
	pTranslateMessage         = user32.NewProc("TranslateMessage")
	pDispatchMessageW         = user32.NewProc("DispatchMessageW")
	pPostQuitMessage          = user32.NewProc("PostQuitMessage")
	pSendMessageW             = user32.NewProc("SendMessageW")
	pBeginPaint               = user32.NewProc("BeginPaint")
	pEndPaint                 = user32.NewProc("EndPaint")
	pInvalidateRect           = user32.NewProc("InvalidateRect")
	pGetClientRect            = user32.NewProc("GetClientRect")
	pLoadCursorW              = user32.NewProc("LoadCursorW")
	pSetCursor                = user32.NewProc("SetCursor")
	pLoadImageW               = user32.NewProc("LoadImageW")
	pSetCapture               = user32.NewProc("SetCapture")
	pReleaseCapture           = user32.NewProc("ReleaseCapture")
	pTrackMouseEvent          = user32.NewProc("TrackMouseEvent")
	pSetTimer                 = user32.NewProc("SetTimer")
	pKillTimer                = user32.NewProc("KillTimer")
	pMessageBoxW              = user32.NewProc("MessageBoxW")
	pGetSystemMetrics         = user32.NewProc("GetSystemMetrics")
	pSystemParametersInfoW    = user32.NewProc("SystemParametersInfoW")
	pAdjustWindowRectEx       = user32.NewProc("AdjustWindowRectEx")
	pAdjustWindowRectExForDpi = user32.NewProc("AdjustWindowRectExForDpi") // Windows 10 1607+
	pGetDpiForWindow          = user32.NewProc("GetDpiForWindow")          // Windows 10 1607+
	pGetDpiForSystem          = user32.NewProc("GetDpiForSystem")          // Windows 10 1607+
	pSetWindowPos             = user32.NewProc("SetWindowPos")
	pGetDC                    = user32.NewProc("GetDC")
	pReleaseDC                = user32.NewProc("ReleaseDC")
	pDrawTextW                = user32.NewProc("DrawTextW")

	pCreateCompatibleDC = gdi32.NewProc("CreateCompatibleDC")
	pDeleteDC           = gdi32.NewProc("DeleteDC")
	pCreateDIBSection   = gdi32.NewProc("CreateDIBSection")
	pSelectObject       = gdi32.NewProc("SelectObject")
	pDeleteObject       = gdi32.NewProc("DeleteObject")
	pBitBlt             = gdi32.NewProc("BitBlt")
	pCreateFontW        = gdi32.NewProc("CreateFontW")
	pSetBkMode          = gdi32.NewProc("SetBkMode")
	pSetTextColor       = gdi32.NewProc("SetTextColor")
	pGetDeviceCaps      = gdi32.NewProc("GetDeviceCaps")
	pGdiFlush           = gdi32.NewProc("GdiFlush")
	pGetStockObject     = gdi32.NewProc("GetStockObject")

	pSHBrowseForFolderW   = shell32.NewProc("SHBrowseForFolderW")
	pSHGetPathFromIDListW = shell32.NewProc("SHGetPathFromIDListW")
	pShellExecuteW        = shell32.NewProc("ShellExecuteW")

	pCoInitializeEx = ole32.NewProc("CoInitializeEx")
	pCoTaskMemFree  = ole32.NewProc("CoTaskMemFree")

	pDwmSetWindowAttribute = dwmapi.NewProc("DwmSetWindowAttribute")

	pGetModuleHandleW = kernel32.NewProc("GetModuleHandleW")
	pAttachConsole    = kernel32.NewProc("AttachConsole")
)

const (
	wmDestroy    = 0x0002
	wmPaint      = 0x000F
	wmClose      = 0x0010
	wmEraseBkgnd = 0x0014
	wmSetCursor  = 0x0020
	wmKeyDown    = 0x0100
	wmTimer      = 0x0113
	wmMouseMove  = 0x0200
	wmLButtonDn  = 0x0201
	wmLButtonUp  = 0x0202
	wmMouseLeave = 0x02A3
	wmDpiChanged = 0x02E0
	wmUser       = 0x0400

	wsCaption     = 0x00C00000
	wsSysMenu     = 0x00080000
	wsMinimizeBox = 0x00020000

	swShow       = 5
	swShowNormal = 1

	vkReturn = 0x0D
	vkEscape = 0x1B
	vkSpace  = 0x20

	htClient = 1

	idcArrow = 32512
	idcHand  = 32649

	imageIcon = 1
	lrShared  = 0x8000

	smCxIcon   = 11
	smCyIcon   = 12
	smCxSmIcon = 49
	smCySmIcon = 50

	spiGetWorkArea = 0x0030

	swpNoZOrder   = 0x0004
	swpNoActivate = 0x0010

	tmeLeave = 0x0002

	dtCenter       = 0x0001
	dtVCenter      = 0x0004
	dtWordBreak    = 0x0010
	dtSingleLine   = 0x0020
	dtCalcRect     = 0x0400
	dtNoPrefix     = 0x0800
	dtPathEllipsis = 0x4000
	dtEndEllipsis  = 0x8000

	logPixelsX      = 88
	defaultGUIFont  = 17
	bkTransparent   = 1
	srcCopy         = 0x00CC0020
	cleartypeQual   = 5
	defaultCharset  = 1
	fwNormal        = 400
	fwSemibold      = 600
	fwBold          = 700
	coinitApartment = 0x2

	mbOK                = 0x0000
	mbOKCancel          = 0x0001
	mbCancelTryContinue = 0x0006
	mbIconError         = 0x0010
	mbIconQuestion      = 0x0020
	mbIconWarning       = 0x0030
	mbIconInfo          = 0x0040
	idOK                = 1
	idCancel            = 2
	idContinue          = 11

	bifReturnOnlyFSDirs = 0x0001
	bifEditBox          = 0x0010
	bifNewDialogStyle   = 0x0040
	bffmInitialized     = 1
	bffmSetSelectionW   = wmUser + 103

	dwmwaDarkModeOld = 19 // Windows 10 before 20H1
	dwmwaDarkMode    = 20
)

type winRect struct{ Left, Top, Right, Bottom int32 }

type winPoint struct{ X, Y int32 }

type wndClassEx struct {
	Size       uint32
	Style      uint32
	WndProc    uintptr
	ClsExtra   int32
	WndExtra   int32
	Instance   uintptr
	Icon       uintptr
	Cursor     uintptr
	Background uintptr
	MenuName   *uint16
	ClassName  *uint16
	IconSm     uintptr
}

type winMsg struct {
	Hwnd    uintptr
	Message uint32
	WParam  uintptr
	LParam  uintptr
	Time    uint32
	Pt      winPoint
}

type paintStruct struct {
	Hdc       uintptr
	Erase     int32
	Paint     winRect
	Restore   int32
	IncUpdate int32
	Reserved  [32]byte
}

type bitmapInfoHeader struct {
	Size          uint32
	Width         int32
	Height        int32
	Planes        uint16
	BitCount      uint16
	Compression   uint32
	SizeImage     uint32
	XPelsPerMeter int32
	YPelsPerMeter int32
	ClrUsed       uint32
	ClrImportant  uint32
}

type trackMouseEvent struct {
	Size      uint32
	Flags     uint32
	Hwnd      uintptr
	HoverTime uint32
}

type browseInfo struct {
	Owner       uintptr
	Root        uintptr
	DisplayName *uint16
	Title       *uint16
	Flags       uint32
	Callback    uintptr
	LParam      uintptr
	Image       int32
}

// call invokes a Win32 function and returns its primary result.
//
// The directive below matters: callers pass Go pointers converted to uintptr,
// and it tells the compiler to keep those objects alive (and off the movable
// stack) for the duration of the call, exactly as it does for LazyProc.Call.
//
//go:uintptrescapes
func call(p *windows.LazyProc, args ...uintptr) uintptr {
	r, _, _ := p.Call(args...)
	return r
}

// available reports whether an optional API exists on this Windows version.
func available(p *windows.LazyProc) bool { return p.Find() == nil }

func utf16(s string) *uint16 {
	p, err := windows.UTF16PtrFromString(s)
	if err != nil { // embedded NUL: drop it rather than fail to draw anything
		p, _ = windows.UTF16PtrFromString(strings.ReplaceAll(s, "\x00", ""))
	}
	return p
}

// ptrFromLParam turns a pointer that Windows passed in a message parameter
// back into a Go pointer. The memory belongs to Windows, not the Go heap.
func ptrFromLParam(lparam uintptr) unsafe.Pointer {
	return unsafe.Add(unsafe.Pointer(nil), lparam)
}

func messageBox(hwnd uintptr, text string, flags uintptr) uintptr {
	return call(pMessageBoxW, hwnd, uintptr(unsafe.Pointer(utf16(text))), uintptr(unsafe.Pointer(utf16(appTitle))), flags)
}

// launcherRunning reports whether a Minecraft Launcher process is open. The
// launcher rewrites its profile list when it exits, which would drop a
// profile added while it was running.
func launcherRunning() bool {
	snap, err := windows.CreateToolhelp32Snapshot(windows.TH32CS_SNAPPROCESS, 0)
	if err != nil {
		return false
	}
	defer windows.CloseHandle(snap)
	var e windows.ProcessEntry32
	e.Size = uint32(unsafe.Sizeof(e))
	for err = windows.Process32First(snap, &e); err == nil; err = windows.Process32Next(snap, &e) {
		switch strings.ToLower(windows.UTF16ToString(e.ExeFile[:])) {
		case "minecraftlauncher.exe", "minecraft.exe":
			return true
		}
	}
	return false
}

var browseStart *uint16 // kept alive while the folder dialog is open

var browseCallback = windows.NewCallback(func(hwnd, msg, lparam, data uintptr) uintptr {
	if msg == bffmInitialized && data != 0 {
		call(pSendMessageW, hwnd, bffmSetSelectionW, 1, data)
	}
	return 0
})

// browseForFolder shows the system folder picker, starting at start.
func browseForFolder(owner uintptr, title, start string) (string, bool) {
	browseStart = utf16(start)
	var display [windows.MAX_PATH]uint16
	bi := browseInfo{
		Owner:       owner,
		DisplayName: &display[0],
		Title:       utf16(title),
		Flags:       bifReturnOnlyFSDirs | bifNewDialogStyle | bifEditBox,
		Callback:    browseCallback,
		LParam:      uintptr(unsafe.Pointer(browseStart)),
	}
	pidl := call(pSHBrowseForFolderW, uintptr(unsafe.Pointer(&bi)))
	if pidl == 0 {
		return "", false
	}
	defer call(pCoTaskMemFree, pidl)
	var path [windows.MAX_PATH]uint16
	if call(pSHGetPathFromIDListW, pidl, uintptr(unsafe.Pointer(&path[0]))) == 0 {
		return "", false
	}
	return windows.UTF16ToString(path[:]), true
}

func openInExplorer(owner uintptr, dir string) {
	call(pShellExecuteW, owner, uintptr(unsafe.Pointer(utf16("open"))), uintptr(unsafe.Pointer(utf16(dir))), 0, 0, swShowNormal)
}
