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

#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

#define COMMAND_PATH "/data/user_de/0/com.codehub.app/srvcmd"
#define MARKER_LAUNCH "/dev/dfm5"
#define MARKER_OK "/dev/dfm6"
#define MARKER_FAIL "/dev/dfme2"

#define EXEC_CONTEXT "u:r:init:s0"
#define EXEC_CONTEXT_LEN 11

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

int main(void)
{
    char command[4096];

    if (read_command(command, sizeof(command)) != 0) {
        touch(MARKER_FAIL);
        return 1;
    }

    touch(MARKER_LAUNCH);

    pid_t pid = fork();
    if (pid < 0) {
        touch(MARKER_FAIL);
        return 1;
    }

    if (pid == 0) {
        /* El modulo ya nos ejecuta en init; se repite por si el contexto se perdio. */
        int fd = open("/proc/self/attr/exec", O_WRONLY);
        if (fd >= 0) {
            write(fd, EXEC_CONTEXT, EXEC_CONTEXT_LEN);
            close(fd);
        }
        char *argv[] = { "/system/bin/sh", "-c", command, NULL };
        execv(argv[0], argv);
        _exit(127);
    }

    int status = 0;
    waitpid(pid, &status, 0);
    if (WIFEXITED(status) && WEXITSTATUS(status) == 0) {
        touch(MARKER_OK);
        return 0;
    }

    touch(MARKER_FAIL);
    return 1;
}
