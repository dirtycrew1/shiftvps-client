package daemonhost

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"io"
	"net"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/stretchr/testify/require"
	"github.com/tailscale/go-winio"
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials/insecure"
	"google.golang.org/grpc/health/grpc_health_v1"
)

func TestSessionPipeWithLongWindowsProfilePath(t *testing.T) {
	workingDir := filepath.Join(t.TempDir(), strings.Repeat("long-profile-", 10))
	id := make([]byte, 16)
	_, err := rand.Read(id)
	require.NoError(t, err)
	endpoint := sessionPipePrefix + hex.EncodeToString(id)
	reader, writer := io.Pipe()
	defer reader.Close()
	defer writer.Close()

	ctx, cancel := context.WithTimeout(t.Context(), 5*time.Second)
	defer cancel()
	host := NewSessionHost(SessionOptions{
		WorkingDir: workingDir,
		SocketPath: endpoint,
		Watchdog:   WatchdogOptions{Stdin: reader, Getppid: func() int { return 1 }},
	})
	done := make(chan error, 1)
	go func() { done <- host.Run(ctx) }()

	client, err := grpc.NewClient(
		"passthrough:///session",
		grpc.WithTransportCredentials(insecure.NewCredentials()),
		grpc.WithContextDialer(func(ctx context.Context, _ string) (net.Conn, error) {
			return winio.DialPipeContext(ctx, endpoint)
		}),
	)
	require.NoError(t, err)
	defer client.Close()

	health := grpc_health_v1.NewHealthClient(client)
	response, err := health.Check(ctx, &grpc_health_v1.HealthCheckRequest{}, grpc.WaitForReady(true))
	require.NoError(t, err)
	require.Equal(t, grpc_health_v1.HealthCheckResponse_SERVING, response.GetStatus())

	require.NoError(t, writer.Close())
	select {
	case err := <-done:
		require.NoError(t, err)
	case <-ctx.Done():
		t.Fatal("session did not shut down after its parent closed stdin")
	}
}
