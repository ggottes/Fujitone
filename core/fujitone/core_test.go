package fujitone

import (
	"encoding/json"
	"testing"
)

// newTestCore opens a Core on a throwaway state directory. The manager and
// SDK open lazily on the first call, exactly as on Android.
func newTestCore(t *testing.T) *Core {
	t.Helper()
	c, err := New(t.TempDir())
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	t.Cleanup(c.Close)
	return c
}

func TestStartsSignedOut(t *testing.T) {
	c := newTestCore(t)
	if c.SignedIn() {
		t.Fatal("SignedIn() = true on a fresh state directory")
	}
	res := c.Accounts()
	if !res.OK || res.Error != nil {
		t.Fatalf("Accounts() = %+v, error = %+v", res, res.Error)
	}
	var accounts []accountInfo
	if err := json.Unmarshal([]byte(res.Data), &accounts); err != nil {
		t.Fatalf("Accounts() data %q is not a JSON array: %v", res.Data, err)
	}
	if len(accounts) != 0 {
		t.Fatalf("Accounts() = %v, want none", accounts)
	}
}

func TestSignOutWithoutAccountsIsNoOp(t *testing.T) {
	c := newTestCore(t)
	for _, force := range []bool{false, true} {
		res := c.SignOut("", force)
		if !res.OK || res.Error != nil {
			t.Fatalf("SignOut(\"\", %v) = ok=%v error=%+v, want ok", force, res.OK, res.Error)
		}
	}
}

func TestCatalogWithoutAccountReturnsTypedError(t *testing.T) {
	c := newTestCore(t)
	for name, call := range map[string]func() *Result{
		"home":   func() *Result { return c.Home("") },
		"search": func() *Result { return c.Search("", "beatles") },
	} {
		res := call()
		if res.OK {
			t.Fatalf("%s() without an account must fail, got data %q", name, res.Data)
		}
		if res.Error == nil {
			t.Fatalf("%s() failed without an Error", name)
		}
		if res.Error.Code != CodeNoAccount {
			t.Fatalf("%s() error code = %q (%s), want %q", name, res.Error.Code, res.Error.Detail, CodeNoAccount)
		}
		if res.Error.Message == "" {
			t.Fatalf("%s() error has no user-facing message", name)
		}
	}
}

func TestSearchWithBlankTermDoesNotNeedAnAccount(t *testing.T) {
	c := newTestCore(t)
	res := c.Search("", "   ")
	if !res.OK || res.Error != nil {
		t.Fatalf("Search(blank) = ok=%v error=%+v, want empty ok result", res.OK, res.Error)
	}
	var out searchJSON
	if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
		t.Fatalf("Search(blank) data %q: %v", res.Data, err)
	}
	if out.Term != "" || len(out.Groups) != 0 {
		t.Fatalf("Search(blank) = %+v, want empty", out)
	}
}

func TestCallWithoutAccountReturnsTypedError(t *testing.T) {
	c := newTestCore(t)
	for name, args := range map[string]string{
		"home":              `{}`,
		"search":            `{"term":"beatles"}`,
		"searchLanding":     `{}`,
		"searchSuggestions": `{"term":"beat"}`,
		"recent":            `{"limit":10}`,
		"account":           `{}`,
		"streamUrl":         `{"trackId":"1440857781","quality":"lossless"}`,
		"page":              `{"kind":"album","id":"1440857781"}`,
		"pageMore":          `{"kind":"album","id":"1440857781","next":"/next"}`,
		"grouping":          `{"name":"music"}`,
		"radio":             `{"seedId":"1440857781"}`,
		"library":           `{}`,
		"libraryPins":       `{}`,
		"libraryPin":        `{"id":"l.1","on":true}`,
		"librarySave":       `{"kind":"album","id":"1","on":true}`,
		"songMenu":          `{"trackId":"1440857781"}`,
		"playlistOwned":     `{"id":"p.1"}`,
		"playlist":          `{"op":"create","title":"Mix"}`,
		"rate":              `{"trackId":"1440857781","on":true}`,
		"deviceSlots":       `{}`,
		"removeDeviceSlot":  `{"guid":"abc"}`,
	} {
		res := c.Call(name, args)
		if res.OK {
			t.Fatalf("Call(%q) without an account must fail, got data %q", name, res.Data)
		}
		if res.Error == nil || res.Error.Message == "" {
			t.Fatalf("Call(%q) failed without a typed error: %+v", name, res.Error)
		}
		if res.Error.Code != CodeNoAccount {
			t.Fatalf("Call(%q) error code = %q (%s), want %q", name, res.Error.Code, res.Error.Detail, CodeNoAccount)
		}
	}
}

func TestCallRejectsUnknownMethodAndBadArguments(t *testing.T) {
	c := newTestCore(t)
	res := c.Call("nope", `{}`)
	if res.OK || res.Error == nil || res.Error.Code != CodeUnknown {
		t.Fatalf("Call(unknown) = ok=%v error=%+v, want code %q", res.OK, res.Error, CodeUnknown)
	}
	res = c.Call("search", `{not json`)
	if res.OK || res.Error == nil || res.Error.Code != CodeUnknown {
		t.Fatalf("Call(search, bad args) = ok=%v error=%+v, want code %q", res.OK, res.Error, CodeUnknown)
	}
}

func TestCallSearchWithBlankTermDoesNotNeedAnAccount(t *testing.T) {
	c := newTestCore(t)
	for _, args := range []string{`{"term":"   "}`, ``, `{}`} {
		res := c.Call("search", args)
		if !res.OK || res.Error != nil {
			t.Fatalf("Call(search, %q) = ok=%v error=%+v, want empty ok result", args, res.OK, res.Error)
		}
		var out searchJSON
		if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
			t.Fatalf("Call(search, %q) data %q: %v", args, res.Data, err)
		}
		if out.Term != "" || len(out.Groups) != 0 {
			t.Fatalf("Call(search, %q) = %+v, want empty", args, out)
		}
	}
}

func TestCallOnClosedCoreRejectsCalls(t *testing.T) {
	c, err := New(t.TempDir())
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	c.Close()
	res := c.Call("home", `{}`)
	if res.OK || res.Error == nil || res.Error.Code != CodeClosed {
		t.Fatalf("Call(home) after Close = ok=%v error=%+v, want code %q", res.OK, res.Error, CodeClosed)
	}
}

func TestNewRejectsMissingDirectory(t *testing.T) {
	if _, err := New("   "); err == nil {
		t.Fatal("New(blank) = nil error")
	}
}

func TestResolveAndPcmWithoutAccountReturnTypedError(t *testing.T) {
	c := newTestCore(t)
	for name, res := range map[string]*Result{
		"resolve": c.Resolve("", "1440857781", "lossless"),
		"pcmOpen": c.PcmOpen("", "1440857781", "lossless"),
	} {
		if res.OK || res.Error == nil {
			t.Fatalf("%s() without an account = ok=%v error=%+v, want typed failure", name, res.OK, res.Error)
		}
		if res.Error.Code == "" || res.Error.Message == "" {
			t.Fatalf("%s() error missing code/message: %+v", name, res.Error)
		}
	}
}

func TestResolveAndPcmRejectBlankTrackID(t *testing.T) {
	c := newTestCore(t)
	if res := c.Resolve("", "  ", "high"); res.OK || res.Error == nil || res.Error.Code != CodeSongID {
		t.Fatalf("Resolve(blank) = ok=%v error=%+v, want code %q", res.OK, res.Error, CodeSongID)
	}
	if res := c.PcmOpen("", "", "high"); res.OK || res.Error == nil || res.Error.Code != CodeSongID {
		t.Fatalf("PcmOpen(blank) = ok=%v error=%+v, want code %q", res.OK, res.Error, CodeSongID)
	}
	if res := c.Call("streamUrl", `{"trackId":"  "}`); res.OK || res.Error == nil || res.Error.Code != CodeSongID {
		t.Fatalf("Call(streamUrl, blank) = ok=%v error=%+v, want code %q", res.OK, res.Error, CodeSongID)
	}
}

func TestPcmHandleOperationsOnUnknownHandle(t *testing.T) {
	c := newTestCore(t)
	if data, err := c.PcmRead(42, 1024); err == nil || data != nil {
		t.Fatalf("PcmRead(unknown) = %d bytes, %v; want error", len(data), err)
	}
	if res := c.PcmSeek(42, 1000); res.OK || res.Error == nil {
		t.Fatalf("PcmSeek(unknown) = %+v; want typed error", res)
	}
	if c.PcmClose(42) {
		t.Fatal("PcmClose(unknown) = true, want false")
	}
}

func TestClosedCoreRejectsCalls(t *testing.T) {
	c, err := New(t.TempDir())
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	c.Close()
	res := c.Accounts()
	if res.OK || res.Error == nil || res.Error.Code != CodeClosed {
		t.Fatalf("Accounts() after Close = ok=%v error=%+v, want code %q", res.OK, res.Error, CodeClosed)
	}
}
