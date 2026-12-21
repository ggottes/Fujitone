package playerprobe

import (
	"github.com/SyngUp/amcore-hiro-go/player"
)

// CompileAndLink reports whether the player module compiles and links into
// the gomobile runtime for the target. It must not be called: player.New with
// a nil session is only used to keep the package in the link.
func CompileAndLink() bool {
	p, err := player.New(nil)
	return err == nil && p != nil
}
