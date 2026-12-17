set -eu
busybox mount --make-rprivate /
for p in system system_ext product; do
 mount -t erofs -o ro /dev/block/mapper/${p}_a /mnt/product
 grep -H 'ro.mi.os.soc.vendor' /mnt/product/{,system/,etc/,system/etc/}build.prop 2>/dev/null || :
 umount /mnt/product
done