# Legacy BIOS boot files

CQFLASH packages the **GRUB4DOS 0.4.6a** Legacy BIOS bootloader files in the APK during CI.

Pinned upstream release:
- Project: https://github.com/chenall/grub4dos
- Release: https://github.com/chenall/grub4dos/releases/tag/2020-08-09-0da21fe
- Archive: https://github.com/chenall/grub4dos/releases/download/2020-08-09-0da21fe/grub4dos-0.4.6a-2020-08-09.7z
- License: GPL-2.0 (see upstream project)

The build extracts the upstream `grldr`, `grldr.mbr` (when present), and `grub.exe` into Android assets. The menu template is `menu.lst`.

**Important:** these are Legacy BIOS bootloader components, not complete operating-system installers. They do not by themselves install the GRUB4DOS MBR code on a USB device, populate the USB with Windows setup files, or make an ordinary XP/2000 ISO bootable. XP/2000 USB setup needs its two-stage text-mode/GUI-mode setup layout and suitable storage drivers. Vista and later require a valid `bootmgr`/BCD/boot.wim setup layout. CQFLASH must install the boot code and copy a correctly prepared setup tree before it can claim to create a bootable Windows installer.
