/* Sits between the car's controller (serial port) and KSW's service (owner, 2026-12-27: "read the data before KSW's slow part").
 * KSW reads one message at a time and needs ~20 ms for each, so its raw recorder falls minutes behind and holds up speed, doors, keys.
 * The relay takes the port itself, passes everything on byte for byte both ways, and only diverts the raw car messages (A1 1D) to
 * the abstract socket "canrelay" (one line each, "1D-00-00-03-4A-…"). KSW never sees those.
 *
 * canrelay [-n] [-m] [-r] [-t seconds] [-u uid] [-p package] <port>
 *   -n  don't mount or restart anything: print the stand-in port (tests)     -r  ask the controller for raw messages
 *   -m  mount only where it runs, not for the whole system (tests)
 *   -t  give the port back after so many seconds                             -u  this app may listen too (else root only)
 *   -p  restart this package's process so it opens the stand-in, and again when the port goes back
 * Giving back: a parent process outlives the worker, whatever way it dies; a power cut undoes everything by itself.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <sched.h>
#include <signal.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <dirent.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <termios.h>
#include <time.h>
#include <unistd.h>

#define MAXC 4
static volatile sig_atomic_t quit;
static void onsig(int s) { (void)s; quit = 1; }
static long long ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000LL + t.tv_nsec / 1000000; }

static void raw_mode(int fd) {
    struct termios t;
    if (tcgetattr(fd, &t)) return;
    cfmakeraw(&t); cfsetspeed(&t, B115200); t.c_cflag |= CLOCAL | CREAD; t.c_cc[VMIN] = 1; t.c_cc[VTIME] = 0;
    tcsetattr(fd, TCSANOW, &t);
}

static void restart(const char *pkg) {
    DIR *d = opendir("/proc"); struct dirent *e;
    if (!d) return;
    while ((e = readdir(d))) {
        char p[300], b[200] = {0}; int f;
        if (e->d_name[0] < '1' || e->d_name[0] > '9') continue;
        snprintf(p, sizeof p, "/proc/%s/cmdline", e->d_name);
        if ((f = open(p, O_RDONLY)) < 0) continue;
        ssize_t n = read(f, b, sizeof b - 1); close(f);
        if (n > 0 && !strcmp(b, pkg)) { fprintf(stderr, "restarting %s (%s)\n", pkg, e->d_name); kill(atoi(e->d_name), SIGKILL); }
    }
    closedir(d);
}

/* Bytes waiting for one side; when that side doesn't read, the oldest behaviour of a serial line: new bytes are lost. */
struct out { unsigned char b[65536]; size_t n; };
static void put(struct out *o, const unsigned char *p, size_t n) { if (o->n + n > sizeof o->b) return; memcpy(o->b + o->n, p, n); o->n += n; }
static void drain(struct out *o, int fd) {
    if (!o->n) return;
    ssize_t w = write(fd, o->b, o->n);
    if (w > 0) { memmove(o->b, o->b + w, o->n - w); o->n -= w; }
}

static int cl[MAXC];
static void tell(const unsigned char *d, int n) {
    char s[800]; int k = 0;
    for (int i = 0; i < n && k < 780; i++) k += sprintf(s + k, i ? "-%02X" : "%02X", d[i]);
    s[k++] = '\n';
    for (int i = 0; i < MAXC; i++) if (cl[i] >= 0) {
        ssize_t w = send(cl[i], s, k, MSG_DONTWAIT | MSG_NOSIGNAL);
        if ((w < 0 && errno != EAGAIN) || (w > 0 && w < k)) { close(cl[i]); cl[i] = -1; }
    }
}

static struct out up, down; /* to KSW, to the controller */
static long nraw, nrest, nbad;
static long long lastraw;
/* The reversing camera (command 11, 01..03: 1 on, 0 off). With raw on, the end of reverse was probably missed and the BMW's picture
 * stayed (2026-12-28): no raw messages from the camera coming on until BACK_MS after it went off. */
#define BACK_MS 5000
static int pausing, cam, held, fast; static long long cam_off, asked; static int tries;
static void ask_raw(int on);
static void camera(int on) {
    if (on) { if (!held) { fprintf(stderr, "%lld camera on: raw paused\n", ms()); ask_raw(0); asked = ms(); tries = 1; } cam = held = 1; fast = 0; }
    else { if (cam) { fprintf(stderr, "%lld camera off\n", ms()); cam_off = ms(); } cam = 0; }
}
/* Every round: the controller may miss a request while it is busy, so it is asked again, three times at most. */
static void hold(long long now) {
    if (held && !cam && now - cam_off >= BACK_MS) { fprintf(stderr, "%lld raw again\n", now); held = 0; ask_raw(1); asked = now; tries = 1; return; }
    if (!asked || now - asked < 1000) return;
    int wrong = held ? now - lastraw < 500 : now - lastraw > 1000;
    if (!wrong) asked = 0;
    else if (tries < 3) { ask_raw(!held); asked = now; tries++; }
    else { fprintf(stderr, "%lld the controller doesn't answer: raw %s\n", now, held ? "goes on" : "stays off"); asked = 0; }
}
/* F2 type cmd len data… check; check = ~sum of everything after F2. Anything that isn't a whole raw message goes on untouched. */
static unsigned char acc[600]; static size_t an;
static void from_mcu(const unsigned char *p, size_t n) {
    while (n || an) {
        size_t c = sizeof acc - an < n ? sizeof acc - an : n;
        memcpy(acc + an, p, c); an += c; p += c; n -= c;
        size_t i = 0;
        while (i < an) {
            if (acc[i] != 0xF2) { size_t j = i; while (j < an && acc[j] != 0xF2) j++; put(&up, acc + i, j - i); i = j; continue; }
            if (an - i < 4) break;
            size_t len = acc[i + 3] + 5u;
            if (an - i < len) break;
            unsigned s = 0; for (size_t k = 1; k < len - 1; k++) s += acc[i + k];
            if ((unsigned char)~s != acc[i + len - 1]) { nbad++; put(&up, acc + i, 1); i++; continue; } /* not a message start: look on from the next byte */
            if (acc[i + 2] == 0xA1 && acc[i + 3] > 8 && acc[i + 4] == 0x1D) { nraw++; lastraw = ms(); tell(acc + i + 4, acc[i + 3]); }
            else {
                nrest++; put(&up, acc + i, len);
                if (pausing && acc[i + 2] == 0x11 && acc[i + 3] >= 2 && acc[i + 4] >= 1 && acc[i + 4] <= 3 && acc[i + 5] <= 1) camera(acc[i + 5]);
                /* The car's summary has the speed: 20 km/h or more four times running with the camera "on" = its end was missed. */
                if (cam && acc[i + 2] == 0xA1 && acc[i + 3] >= 9 && acc[i + 4] == 0x19) {
                    int v = acc[i + 11] * 256 + acc[i + 12]; fast = v >= 20 && v <= 280 ? fast + 1 : 0;
                    if (fast >= 4) { fprintf(stderr, "%lld STUCK: driving %d km/h, camera still on\n", ms(), v); camera(0); }
                }
            }
            i += len;
        }
        memmove(acc, acc + i, an - i); an -= i;
        if (!n) break;
    }
}
/* Half a message that never ends (line noise) mustn't wait for ever. */
static void flush_part(void) { if (an) { put(&up, acc, an); an = 0; } }

static void ask_raw(int on) {
    unsigned char on_[] = {0xF2, 0, 0x70, 3, 0x0F, 1, 0, 0}, off[] = {0xF2, 0, 0x70, 2, 0x0F, 0, 0};
    unsigned char *m = on ? on_ : off; size_t n = on ? sizeof on_ : sizeof off; unsigned s = 0;
    for (size_t k = 1; k < n - 1; k++) s += m[k];
    m[n - 1] = (unsigned char)~s; put(&down, m, n);
}

static int listen_on(void) {
    struct sockaddr_un a = {.sun_family = AF_UNIX}; const char *nm = "canrelay";
    memcpy(a.sun_path + 1, nm, strlen(nm));
    int s = socket(AF_UNIX, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    if (s < 0 || bind(s, (void *)&a, offsetof(struct sockaddr_un, sun_path) + 1 + strlen(nm)) || listen(s, 4)) return -1;
    return s;
}

static int work(int port, int master, int lis, int raw, long secs, int uid) {
    long long t0 = ms(), stat = t0, lastin = t0, stopping = 0, stuck = 0; long r0 = 0, o0 = 0;
    for (int i = 0; i < MAXC; i++) cl[i] = -1;
    prctl(PR_SET_PDEATHSIG, SIGTERM);
    fcntl(port, F_SETFL, O_RDWR | O_NONBLOCK); fcntl(master, F_SETFL, O_RDWR | O_NONBLOCK);
    if (raw) ask_raw(1);
    pausing = raw;
    for (;;) {
        long long now = ms();
        if (!stopping && (quit || (secs && now - t0 > secs * 1000))) { if (raw) ask_raw(0); stopping = now; }
        /* Not before the controller really stopped: leftover raw messages would hold KSW up again. */
        if (stopping && now - stopping > (raw ? 1500 : 100) && (now - lastraw > 1500 || now - stopping > 60000)) { if (raw) fprintf(stderr, "raw stopped %lld ms after asking\n", lastraw > stopping ? lastraw - stopping : 0); break; }
        struct pollfd f[3 + MAXC] = {{port, POLLIN | (down.n ? POLLOUT : 0), 0}, {master, POLLIN | (up.n ? POLLOUT : 0), 0}, {lis, POLLIN, 0}};
        for (int i = 0; i < MAXC; i++) f[3 + i] = (struct pollfd){cl[i], POLLIN, 0};
        if (poll(f, 3 + MAXC, 200) < 0 && errno != EINTR) return 3;
        unsigned char b[4096]; ssize_t n;
        if (f[0].revents & POLLIN) { n = read(port, b, sizeof b); if (n > 0) { from_mcu(b, n); lastin = ms(); } else if (n == 0 || errno != EAGAIN) return 4; }
        else if (f[0].revents & (POLLERR | POLLHUP | POLLNVAL)) return 4;
        if (an && ms() - lastin > 300) flush_part();
        if (f[1].revents & POLLIN) { n = read(master, b, sizeof b); if (n > 0) put(&down, b, n); }
        if (pausing && !stopping) hold(ms());
        drain(&up, master); drain(&down, port);
        /* KSW reads nothing for 15 s: its messages (keys, camera) matter more than ours. Everything goes back as it was. */
        if (up.n < 512) stuck = 0; else if (!stuck) stuck = now; else if (now - stuck > 15000 && !quit) { fprintf(stderr, "KSW doesn't read: giving up\n"); quit = 1; }
        if (f[2].revents & POLLIN) {
            int c = accept4(lis, NULL, NULL, SOCK_CLOEXEC); struct ucred u = {0}; socklen_t l = sizeof u; int ok = 0;
            if (c >= 0) {
                getsockopt(c, SOL_SOCKET, SO_PEERCRED, &u, &l); /* positions pass here: not for every app */
                if (u.uid == 0 || (int)u.uid == uid || u.uid == getuid()) for (int i = 0; i < MAXC && !ok; i++) if (cl[i] < 0) { cl[i] = c; ok = 1; }
                if (!ok) close(c);
            }
        }
        for (int i = 0; i < MAXC; i++) if (cl[i] >= 0 && f[3 + i].revents) { n = recv(cl[i], b, sizeof b, MSG_DONTWAIT); if (n == 0 || (n < 0 && errno != EAGAIN)) { close(cl[i]); cl[i] = -1; } }
        if (now - stat >= 5000) { fprintf(stderr, "%lld s: %ld raw/s, %ld other/s, bad %ld, waiting for KSW %zu\n", (now - t0) / 1000, (nraw - r0) * 1000 / (long)(now - stat), (nrest - o0) * 1000 / (long)(now - stat), nbad, up.n); stat = now; r0 = nraw; o0 = nrest; }
    }
    fprintf(stderr, "end: %ld raw, %ld other, bad %ld\n", nraw, nrest, nbad);
    return 0;
}

int main(int c, char **v) {
    int o, dry = 0, here = 0, raw = 0, uid = -1; long secs = 0; const char *pkg = NULL;
    while ((o = getopt(c, v, "nmrt:u:p:")) != -1) switch (o) {
        case 'n': dry = 1; break; case 'm': here = 1; break; case 'r': raw = 1; break; case 't': secs = atol(optarg); break; case 'u': uid = atoi(optarg); break; case 'p': pkg = optarg; break; default: return 2;
    }
    if (optind >= c) return 2;
    const char *dev = v[optind];
    if (!dry && !here) { int ns = open("/proc/1/ns/mnt", O_RDONLY | O_CLOEXEC); if (ns < 0 || setns(ns, CLONE_NEWNS)) { perror("mount namespace"); return 1; } }
    int lis = listen_on(); if (lis < 0) { fprintf(stderr, "already running\n"); return 1; } /* before the port is touched */
    struct stat st; char who[64] = {0};
    int port = open(dev, O_RDWR | O_NOCTTY | O_NONBLOCK | O_CLOEXEC); if (port < 0 || fstat(port, &st) || !isatty(port)) { perror(dev); return 1; }
    int m = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC); if (m < 0 || grantpt(m) || unlockpt(m) || ptsname_r(m, who, sizeof who)) { perror("pty"); return 1; }
    int keep = open(who, O_RDWR | O_NOCTTY | O_CLOEXEC); if (keep < 0) { perror(who); return 1; } /* open once, or reading fails while KSW restarts */
    raw_mode(keep); raw_mode(port);
    chown(who, st.st_uid, st.st_gid); chmod(who, st.st_mode & 0777);
    printf("%s\n", who); fflush(stdout);
    struct sigaction sa = {.sa_handler = onsig}; sigaction(SIGTERM, &sa, 0); sigaction(SIGINT, &sa, 0); sigaction(SIGHUP, &sa, 0); signal(SIGPIPE, SIG_IGN);
    if (!dry && mount(who, dev, NULL, MS_BIND, NULL)) { perror("mount"); return 1; }
    pid_t boss = getpid(), kid = fork();
    if (kid == 0) {
        int r = work(port, m, lis, raw, secs, uid);
        if (getppid() != boss && !dry) { umount2(dev, MNT_DETACH); if (pkg) restart(pkg); } /* the parent was killed: nobody else would do it */
        _exit(r);
    }
    if (kid > 0 && pkg) restart(pkg);
    int s = 0;
    if (kid > 0) while (waitpid(kid, &s, 0) < 0 && errno == EINTR) if (quit) kill(kid, SIGTERM);
    if (!dry) { if (umount2(dev, MNT_DETACH)) perror("umount"); if (pkg) restart(pkg); }
    fprintf(stderr, "port given back (worker %s %d)\n", WIFSIGNALED(s) ? "killed by" : "ended with", WIFSIGNALED(s) ? WTERMSIG(s) : WEXITSTATUS(s));
    return kid > 0 && WIFEXITED(s) ? WEXITSTATUS(s) : 1;
}
