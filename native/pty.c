/* aivrelon-pty: runs a program on a pseudo-terminal of its own and passes the bytes both ways.
 *
 * usage: aivrelon-pty <rows> <columns> <program> [arguments...]
 *
 * What the program writes comes out of stdout as it is. stdin brings frames: a byte that says what it is,
 * four bytes of length (big endian) and the data. 'd' is typed text, 's' is a new size: rows and columns,
 * two bytes each. When stdin ends, the program is hung up.
 */
#include <errno.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>
#ifdef __APPLE__
#include <util.h>
#else
#include <pty.h>
#endif

static int write_all(int to, const unsigned char *data, size_t length) {
    while (length > 0) {
        ssize_t done = write(to, data, length);
        if (done < 0 && errno == EINTR) continue;
        if (done <= 0) return 0;
        data += done;
        length -= (size_t) done;
    }
    return 1;
}

int main(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "usage: aivrelon-pty rows columns program [arguments...]\n");
        return 2;
    }
    struct winsize size = {0};
    size.ws_row = (unsigned short) atoi(argv[1]);
    size.ws_col = (unsigned short) atoi(argv[2]);
    int terminal;
    pid_t child = forkpty(&terminal, NULL, NULL, &size);
    if (child < 0) {
        perror("forkpty");
        return 1;
    }
    if (child == 0) {
        /* Java ignores some signals; a shell must get them. */
        signal(SIGINT, SIG_DFL);
        signal(SIGQUIT, SIG_DFL);
        signal(SIGPIPE, SIG_DFL);
        signal(SIGHUP, SIG_DFL);
        sigset_t none;
        sigemptyset(&none);
        sigprocmask(SIG_SETMASK, &none, NULL);
        execvp(argv[3], argv + 3);
        perror(argv[3]);
        _exit(127);
    }
    signal(SIGPIPE, SIG_IGN);

    static unsigned char output[65536], input[1 << 20];
    size_t held = 0;
    struct pollfd watched[2] = {{0, POLLIN, 0}, {terminal, POLLIN, 0}};
    for (;;) {
        if (poll(watched, 2, -1) < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (watched[1].revents & (POLLIN | POLLHUP | POLLERR)) {
            ssize_t got = read(terminal, output, sizeof output);
            if (got <= 0 || !write_all(1, output, (size_t) got)) break;
        }
        if (watched[0].revents & (POLLIN | POLLHUP | POLLERR)) {
            ssize_t got = read(0, input + held, sizeof input - held);
            if (got <= 0) {
                kill(-child, SIGHUP);
                break;
            }
            held += (size_t) got;
            size_t at = 0;
            while (held - at >= 5) {
                uint32_t length = (uint32_t) input[at + 1] << 24 | (uint32_t) input[at + 2] << 16
                    | (uint32_t) input[at + 3] << 8 | (uint32_t) input[at + 4];
                if (length > sizeof input - 5) return 1;
                if (held - at - 5 < length) break;
                unsigned char *data = input + at + 5;
                if (input[at] == 'd') write_all(terminal, data, length);
                else if (input[at] == 's' && length == 4) {
                    size.ws_row = (unsigned short) (data[0] << 8 | data[1]);
                    size.ws_col = (unsigned short) (data[2] << 8 | data[3]);
                    ioctl(terminal, TIOCSWINSZ, &size);
                }
                at += 5 + length;
            }
            for (size_t i = at; i < held; i++) input[i - at] = input[i];
            held -= at;
        }
    }
    close(terminal);
    int status = 0;
    if (waitpid(child, &status, 0) < 0) return 1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}
