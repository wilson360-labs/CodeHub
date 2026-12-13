/*
 * CodeSu: arranque del servidor con root temporal.
 *
 * El modulo de kernel (dfroot.ko) se carga sin privilegios gracias al exploit
 * CVE-2026-43284, desactiva SELinux, parchea las comprobaciones de Samsung
 * (DEFEX) y lanza este binario con el contexto "u:r:init:s0" y uid 0.
 *
 * Este bootstrap no instala un gestor de root: lee el comando que CodeSu
 * escribio antes de lanzar el exploit y lo ejecuta como root. Asi el servidor
 * Binder de CodeSu arranca directamente con uid 0, sin pedir permisos a otra
 * aplicacion y sin depender de un gestor externo.
 *
 * SPDX-License-Identifier: GPL-2.0-only
 */

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#define COMMAND_PATH "/data/user/0/com.codehub.app/srvcmd"
#define MARKER_LAUNCH "/dev/dfm5"
#define MARKER_OK "/dev/dfm6"
#define MARKER_FAIL "/dev/dfme2"

/* Clase y nombre de proceso del servidor Shizuku empaquetado por CodeSu. */
#define SERVER_CLASS_MARK "rikka.shizuku.server.ShizukuService"
#define SERVER_PROCESS_MARK "codehub_codesu_server"

#define SERVER_WAIT_SECONDS 25

static void touch(const char *path)
{
    int fd = open(path, O_CREAT | O_WRONLY, 0666);
    if (fd >= 0)
        close(fd);
}

/* Lee el comando de arranque escrito por CodeSu. */
static int read_command(char *buf, size_t cap)
{
    int fd = open(COMMAND_PATH, O_RDONLY);
    if (fd < 0)
        return -1;
    ssize_t n = read(fd, buf, cap - 1);
    close(fd);
    if (n <= 0)
        return -1;
    buf[n] = '\0';
    while (n > 0 && (buf[n - 1] == '\n' || buf[n - 1] == '\r'))
        buf[--n] = '\0';
    return n > 0 ? 0 : -1;
}

/* Busca el proceso del servidor. root_only exige que pertenezca a uid 0. */
static int find_server_pid(int root_only)
{
    DIR *dir = opendir("/proc");
    if (!dir)
        return -1;
    struct dirent *entry;
    int found = -1;
    while ((entry = readdir(dir)) != NULL) {
        const char *name = entry->d_name;
        if (name[0] < '0' || name[0] > '9')
            continue;

        char proc_path[64];
        snprintf(proc_path, sizeof(proc_path), "/proc/%s", name);
        struct stat process_stat;
        if (stat(proc_path, &process_stat) != 0)
            continue;
        if (root_only && process_stat.st_uid != 0)
            continue;

        char path[96];
        snprintf(path, sizeof(path), "/proc/%s/cmdline", name);
        int fd = open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0)
            continue;
        char buf[1024];
        size_t used = 0;
        while (used < sizeof(buf) - 1) {
            ssize_t n = read(fd, buf + used, sizeof(buf) - 1 - used);
            if (n <= 0)
                break;
            used += (size_t)n;
        }
        close(fd);
        if (used == 0)
            continue;

        /* cmdline separa cada argumento con NUL. El nombre de la clase suele
         * ser el ultimo argumento, asi que todos los NUL deben convertirse
         * en espacios antes de buscar el servidor. */
        for (size_t i = 0; i < used; i++) {
            if (buf[i] == '\0')
                buf[i] = ' ';
        }
        buf[used] = '\0';
        if (strstr(buf, SERVER_CLASS_MARK) || strstr(buf, SERVER_PROCESS_MARK)) {
            found = atoi(name);
            break;
        }
    }
    closedir(dir);
    return found;
}

/* Cierra un servidor shell previo para que el Binder nuevo sea uid 0. */
static void stop_previous_server(void)
{
    int pid = find_server_pid(0);
    if (pid > 0) {
        kill(pid, SIGTERM);
        sleep(1);
    }
    pid = find_server_pid(0);
    if (pid > 0)
        kill(pid, SIGKILL);
}

/* True cuando el proceso del servidor CodeSu esta en pie y pertenece a uid 0. */
static int server_running(void)
{
    return find_server_pid(1) > 0;
}

/* Espera a que el servidor aparezca; el modulo ya paro el payload cuando este
 * binario termina, asi que el tiempo aqui es el presupuesto del arranque. */
static int wait_for_server(void)
{
    for (int elapsed = 0; elapsed < SERVER_WAIT_SECONDS; elapsed++) {
        if (server_running())
            return 0;
        sleep(1);
    }
    return server_running() ? 0 : -1;
}

int main(void)
{
    char command[4096];

    if (read_command(command, sizeof(command)) != 0) {
        touch(MARKER_FAIL);
        return 1;
    }

    stop_previous_server();
    touch(MARKER_LAUNCH);

    pid_t pid = fork();
    if (pid < 0) {
        touch(MARKER_FAIL);
        return 1;
    }

    if (pid == 0) {
        /* El modulo ya nos ejecuta con el contexto de init; se repite por si el
         * contexto se perdio al atravesar la shell. */
        int fd = open("/proc/self/attr/exec", O_WRONLY);
        if (fd >= 0) {
            static const char init_ctx[] = "u:r:init:s0";
            write(fd, init_ctx, sizeof(init_ctx) - 1);
            close(fd);
        }
        char *argv[] = { "/system/bin/sh", "-c", command, NULL };
        execv(argv[0], argv);
        _exit(127);
    }

    while (waitpid(pid, NULL, 0) < 0) {
        if (errno != EINTR) {
            touch(MARKER_FAIL);
            return 1;
        }
    }

    /* La shell lanza el servidor en segundo plano y sale: el exito real es que
     * el proceso del servidor aparezca, no el codigo de salida de la shell. */
    if (server_running() || wait_for_server() == 0) {
        touch(MARKER_OK);
        return 0;
    }

    touch(MARKER_FAIL);
    return 1;
}
