/* System sockets first: slipstream.h uses struct sockaddr_storage in a struct definition. */
#include <sys/socket.h>
#include <netinet/in.h>

#define SLIPSTREAM_NO_SIGNAL 1
#include "HydraSlipstream.h"
#include "slipstream.h"

#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include <picoquic.h>
#include <picosocks.h>
#include <slipstream_sockloop.h>

/* The upstream client keeps its state in file-static variables and runs one packet loop per process,
 * so exactly one client per process is supported — enough for the tunnel extension. */

static pthread_t hydra_thread;
static int hydra_thread_started = 0;
static volatile int hydra_state = HYDRA_SLIPSTREAM_STOPPED;

static struct {
    uint16_t listen_port;
    char domain[254];
    char* resolvers[16];
    size_t resolver_count;
    char cc[16];
    int keep_alive_ms;
} hydra_args;

static void hydra_sleep_ms(int ms) {
    struct timespec pause = { 0, (long)ms * 1000L * 1000L };
    nanosleep(&pause, NULL);
}

/* The resolver text is copied: the caller's strings may go away before the thread starts. */
static char* hydra_copy_string(const char* s) {
    size_t n = strlen(s) + 1;
    char* copy = malloc(n);
    if (copy != NULL) memcpy(copy, s, n);
    return copy;
}

/* "host", "host:port", "[v6]" or "[v6]:port" → host without brackets and port (53 unless given). */
static int hydra_split_resolver(const char* text, char* host, size_t host_size, int* port) {
    *port = 53;
    const char* s = text;
    if (*s == '[') {
        const char* end = strchr(s, ']');
        if (end == NULL) return -1;
        size_t n = (size_t)(end - s - 1);
        if (n == 0 || n >= host_size) return -1;
        memcpy(host, s + 1, n);
        host[n] = '\0';
        if (end[1] == ':') *port = atoi(end + 2);
    } else {
        const char* colon = strrchr(s, ':');
        /* Several colons without brackets: a bare IPv6 address, not a port. */
        if (colon != NULL && strchr(s, ':') == colon) {
            size_t n = (size_t)(colon - s);
            if (n == 0 || n >= host_size) return -1;
            memcpy(host, s, n);
            host[n] = '\0';
            *port = atoi(colon + 1);
        } else {
            size_t n = strlen(s);
            if (n == 0 || n >= host_size) return -1;
            memcpy(host, s, n + 1);
        }
    }
    return (*port > 0 && *port <= 65535) ? 0 : -1;
}

static void hydra_free_resolvers(void) {
    for (size_t i = 0; i < hydra_args.resolver_count; i++) {
        free(hydra_args.resolvers[i]);
        hydra_args.resolvers[i] = NULL;
    }
    hydra_args.resolver_count = 0;
}

static void* hydra_main(void* unused) {
    (void)unused;
    address_t* addresses = calloc(hydra_args.resolver_count, sizeof(address_t));
    if (addresses == NULL) {
        fprintf(stderr, "Slipstream: out of memory\n");
        hydra_state = HYDRA_SLIPSTREAM_FINISHED;
        return NULL;
    }
    size_t count = 0;
    for (size_t i = 0; i < hydra_args.resolver_count; i++) {
        address_t addr;
        memset(&addr, 0, sizeof(addr));
        int is_name = 0;
        char host[256];
        int port = 53;
        if (hydra_split_resolver(hydra_args.resolvers[i], host, sizeof(host), &port) != 0 ||
            picoquic_get_server_address(host, port, &addr.server_address, &is_name) != 0) {
            fprintf(stderr, "Slipstream: cannot resolve resolver '%s'\n", hydra_args.resolvers[i]);
            continue;
        }
        addresses[count++] = addr;
    }
    int ret = -1;
    if (count > 0) {
        slipstream_client_set_listen_address("127.0.0.1");
        ret = picoquic_slipstream_client(hydra_args.listen_port, addresses, count, hydra_args.domain,
                                         hydra_args.cc, false, (size_t)hydra_args.keep_alive_ms);
    }
    free(addresses);
    hydra_free_resolvers();
    if (ret != 0) {
        fprintf(stderr, "Slipstream: client finished, code %d\n", ret);
    }
    hydra_state = HYDRA_SLIPSTREAM_FINISHED;
    return NULL;
}

int hydra_slipstream_start(const hydra_slipstream_params* params) {
    if (params == NULL || params->domain == NULL || params->domain[0] == '\0' || params->resolvers == NULL ||
        params->resolver_count == 0 || params->resolver_count > 16 || params->listen_port == 0) {
        return 1;
    }
    if (hydra_state == HYDRA_SLIPSTREAM_STARTING || hydra_state == HYDRA_SLIPSTREAM_LISTENING) {
        return 1;
    }
    if (hydra_thread_started) {
        pthread_join(hydra_thread, NULL);
        hydra_thread_started = 0;
    }
    memset(&hydra_args, 0, sizeof(hydra_args));
    hydra_args.listen_port = params->listen_port;
    if (strlen(params->domain) >= sizeof(hydra_args.domain)) return 1;
    strcpy(hydra_args.domain, params->domain);
    strncpy(hydra_args.cc, params->congestion_control != NULL ? params->congestion_control : "dcubic",
            sizeof(hydra_args.cc) - 1);
    hydra_args.keep_alive_ms = params->keep_alive_interval_ms < 0 ? 0 : params->keep_alive_interval_ms;
    for (size_t i = 0; i < params->resolver_count; i++) {
        char host[256];
        int port = 53;
        char text[280];
        if (params->resolvers[i] == NULL || hydra_split_resolver(params->resolvers[i], host, sizeof(host), &port) != 0) {
            hydra_free_resolvers();
            return 1;
        }
        if (strchr(host, ':') != NULL) {
            snprintf(text, sizeof(text), "[%s]:%d", host, port);
        } else {
            snprintf(text, sizeof(text), "%s:%d", host, port);
        }
        hydra_args.resolvers[i] = hydra_copy_string(text);
        if (hydra_args.resolvers[i] == NULL) {
            hydra_free_resolvers();
            return 1;
        }
        hydra_args.resolver_count = i + 1;
    }
    slipstream_bound_if_index = (int)params->bound_interface_index;
    /* should_shutdown is reset by the client itself when it starts (slipstream-hydra-mobile.patch). */
    hydra_state = HYDRA_SLIPSTREAM_STARTING;
    if (pthread_create(&hydra_thread, NULL, hydra_main, NULL) != 0) {
        hydra_state = HYDRA_SLIPSTREAM_STOPPED;
        slipstream_bound_if_index = 0;
        hydra_free_resolvers();
        return 2;
    }
    hydra_thread_started = 1;
    for (int waited_ms = 0; waited_ms < 2000; waited_ms += 20) {
        if (slipstream_client_listening) {
            hydra_state = HYDRA_SLIPSTREAM_LISTENING;
            return 0;
        }
        if (hydra_state == HYDRA_SLIPSTREAM_FINISHED) return 2;
        hydra_sleep_ms(20);
    }
    if (slipstream_client_listening) {
        hydra_state = HYDRA_SLIPSTREAM_LISTENING;
        return 0;
    }
    return 3;
}

void hydra_slipstream_stop(void) {
    slipstream_client_request_stop();
    if (hydra_thread_started) {
        pthread_join(hydra_thread, NULL);
        hydra_thread_started = 0;
    }
    hydra_state = HYDRA_SLIPSTREAM_STOPPED;
    slipstream_bound_if_index = 0;
}

int hydra_slipstream_state(void) {
    return hydra_state;
}
