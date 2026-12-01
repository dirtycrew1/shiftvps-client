//go:build !windows

package daemonhost

import "github.com/xchacha20-poly1305/husi/libcore/v2/coresvc"

func startSessionEndpoint(host *coresvc.Host, endpoint string) error {
	return host.Start(endpoint)
}
