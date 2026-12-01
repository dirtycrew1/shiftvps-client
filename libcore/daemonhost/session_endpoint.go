package daemonhost

import (
	"path/filepath"
	"strings"

	"github.com/xchacha20-poly1305/husi/libcore/v2/coresvc"
)

const sessionPipePrefix = `\\.\pipe\shiftvps-session-`

func sessionEndpoint(workingDir, endpoint string) string {
	if endpoint == "" {
		return coresvc.SocketPath(workingDir)
	}
	if !filepath.IsAbs(endpoint) && !strings.HasPrefix(endpoint, sessionPipePrefix) {
		return filepath.Join(workingDir, endpoint)
	}
	return endpoint
}
