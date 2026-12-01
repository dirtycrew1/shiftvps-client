package daemonhost

import (
	"encoding/hex"
	"fmt"
	"strings"

	"github.com/tailscale/go-winio"
	"github.com/xchacha20-poly1305/husi/libcore/v2/coresvc"
	"golang.org/x/sys/windows"
)

func startSessionEndpoint(host *coresvc.Host, endpoint string) error {
	id, isPipe := strings.CutPrefix(endpoint, sessionPipePrefix)
	if !isPipe {
		return host.Start(endpoint)
	}
	decoded, err := hex.DecodeString(id)
	if err != nil || len(decoded) != 16 {
		return fmt.Errorf("invalid session pipe name")
	}
	user, err := windows.GetCurrentProcessToken().GetTokenUser()
	if err != nil {
		return fmt.Errorf("read session user SID: %w", err)
	}
	listener, err := winio.ListenPipe(endpoint, &winio.PipeConfig{
		SecurityDescriptor: "D:P(D;;GA;;;NU)(A;;GA;;;" + user.User.Sid.String() + ")",
		InputBufferSize:    pipeBufferSize,
		OutputBufferSize:   pipeBufferSize,
	})
	if err != nil {
		return fmt.Errorf("listen on session pipe: %w", err)
	}
	if err := host.StartOn(listener); err != nil {
		_ = listener.Close()
		return err
	}
	return nil
}
