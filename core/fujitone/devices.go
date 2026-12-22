package fujitone

import "strings"

// deviceSlotJSON is one Apple device slot bound to an Apple ID. The names are
// flattened from amcore's DeviceSlot so the Kotlin side never sees amcore
// types.
type deviceSlotJSON struct {
	GUID           string `json:"guid"`
	DeviceName     string `json:"deviceName,omitempty"`
	ProductName    string `json:"productName,omitempty"`
	RegisterDate   string `json:"registerDate,omitempty"`
	DaysRemaining  string `json:"daysRemaining,omitempty"`
	UnlinkDisabled bool   `json:"unlinkDisabled,omitempty"`
	Removable      bool   `json:"removable,omitempty"`
	Current        bool   `json:"current,omitempty"`
}

type deviceSlotsJSON struct {
	Total     int              `json:"total"`
	Limit     int              `json:"limit"`
	Removable int              `json:"removable"`
	Locked    int              `json:"locked"`
	AtLimit   bool             `json:"atLimit"`
	Slots     []deviceSlotJSON `json:"slots"`
}

// deviceSlots lists the remote device slots bound to an Apple Account.
func (c *Core) deviceSlots(accountID string) *Result {
	mgr, err := c.manager()
	if err != nil {
		return fail(err)
	}
	sel := strings.TrimSpace(accountID)
	list, err := mgr.ListDeviceSlots(accountCtx(sel), sel)
	if err != nil {
		return fail(err)
	}
	out := deviceSlotsJSON{Slots: []deviceSlotJSON{}}
	if list == nil {
		return ok(out)
	}
	out.Total = list.Total
	out.Limit = list.Limit
	out.Removable = list.RemovableCount
	out.Locked = list.LockedCount
	out.AtLimit = list.AtLimit
	for _, s := range list.Slots {
		out.Slots = append(out.Slots, deviceSlotJSON{
			GUID:           s.GUID,
			DeviceName:     s.DeviceName,
			ProductName:    s.ProductName,
			RegisterDate:   s.RegisterDate,
			DaysRemaining:  s.DaysRemaining,
			UnlinkDisabled: s.UnlinkDisabled,
			Removable:      s.Removable,
			Current:        s.IsCurrentDevice,
		})
	}
	return ok(out)
}

// removeDeviceSlot unbinds one remote device slot from the account.
func (c *Core) removeDeviceSlot(accountID, guid string) *Result {
	mgr, err := c.manager()
	if err != nil {
		return fail(err)
	}
	sel := strings.TrimSpace(accountID)
	guid = strings.TrimSpace(guid)
	if guid == "" {
		return fail(&Error{Code: CodeUnknown, Message: "Couldn't unbind that device.", Detail: "device slot guid is empty"})
	}
	if err := mgr.RemoveDeviceSlot(accountCtx(sel), sel, guid); err != nil {
		return fail(err)
	}
	return ok(nil)
}
