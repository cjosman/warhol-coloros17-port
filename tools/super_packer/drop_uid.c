#include <grp.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

int main(int argc, char *argv[]) {
    if (getuid() != 0 || argc != 4 || strcmp(argv[2], "-c")) return 2;
    uid_t uid;
    if (!strcmp(argv[1], "2000")) uid = 2000;
    else if (!strcmp(argv[1], "1000")) uid = 1000;
    else return 2;
    if (setgroups(0, NULL) || setgid(uid) || setuid(uid)) {
        perror("drop privileges");
        return 3;
    }
    execl("/system/bin/sh", "sh", "-c", argv[3], (char *)NULL);
    perror("exec sh");
    return 4;
}
