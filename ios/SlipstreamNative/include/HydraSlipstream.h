#ifndef HYDRA_SLIPSTREAM_H
#define HYDRA_SLIPSTREAM_H

/* Hydra (0.8.7): the Slipstream client (github.com/EndPositive/slipstream v0.1.1, Apache-2.0) as an in-process
 * library for the iOS Packet Tunnel extension, where child processes are not allowed.
 *
 * One client per process. The TCP listener of the client is a transparent forwarder to the SOCKS5 server behind
 * the tunnel: sing-box speaks SOCKS5 with it. The listener is bound to 127.0.0.1 only. */

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct hydra_slipstream_params {
    /* Loopback TCP listener. */
    uint16_t listen_port;
    /* Tunnel domain: the name for which the Slipstream server is the authoritative NS. */
    const char* domain;
    /* Resolvers "host:port" or "[v6]:port" (IP addresses or names); the first one is tried first. */
    const char* const* resolvers;
    size_t resolver_count;
    /* "dcubic" (as upstream by default) or "bbr". */
    const char* congestion_control;
    /* Keep-alive interval in milliseconds, 0 disables it. */
    int keep_alive_interval_ms;
    /* Physical interface index for the QUIC socket (IP_BOUND_IF), so that the packets of the client itself
     * never enter the tunnel it serves. 0 — the system default route. */
    uint32_t bound_interface_index;
} hydra_slipstream_params;

/* State of the client. */
enum {
    HYDRA_SLIPSTREAM_STOPPED = 0,
    HYDRA_SLIPSTREAM_STARTING = 1,
    HYDRA_SLIPSTREAM_LISTENING = 2,
    /* The client left: server unreachable, connection closed by the server, or a stop was requested. */
    HYDRA_SLIPSTREAM_FINISHED = 3,
};

/* Starts the client on its own thread and waits (at most ~2 seconds) until the listener is bound.
 * Returns 0 when the listener accepts connections on 127.0.0.1:<listen_port>; the QUIC handshake with the
 * server continues in the background — a ready listener says nothing about the tunnel being up.
 * Returns a non-zero code: 1 — bad arguments, 2 — the client left before the listener was bound, 3 — the
 * listener was not bound in time. */
int hydra_slipstream_start(const hydra_slipstream_params* params);

/* Asks the client to stop and waits until its thread is over (at most a few seconds). Idempotent, also
 * safe when the client is not running. */
void hydra_slipstream_stop(void);

int hydra_slipstream_state(void);

#ifdef __cplusplus
}
#endif

#endif
