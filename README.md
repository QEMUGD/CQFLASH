# CQFLASH 0.3

CQFLASH is a free Android USB preparation utility with a Windows XP-inspired interface. It is designed to work with USB flash drives and USB microSD card readers, including the Kingston reader being used for development.

## User interface
- XP-style blue title bar, red X close button, classic buttons, and a green progress bar.
- The title-bar X is the only in-app close control. It will not close while a card operation is running.
- OS profiles include Windows 3.1 through Windows 10, Linux, Android-x86, FreeBSD, and other disk images.

## Implemented USB storage operations
The app contains a USB Mass Storage Bulk-Only Transport (BOT) SCSI backend:
- Read the card's capacity using SCSI READ CAPACITY(10).
- Format a supported 512-byte-sector card as one MBR FAT32 partition.
- Raw-write a selected image to the card in chunks and read each chunk back to verify it.

Formatting is a quick filesystem setup, not a secure erase: it replaces partition/filesystem metadata and initializes FAT structures, but does not overwrite every data sector. The formatter currently uses a single MBR FAT32 partition and supports cards up to 2 TiB with 512-byte sectors.

Raw writing replaces the card's partition table and contents covered by the image. Use only a disk image that is designed for direct raw writing (commonly many hybrid Linux, Android-x86, and FreeBSD images). The app checks that the image fits the card. The final partial sector is zero-padded. A successful read-back verification is reported after writing.

## ISO modification
The ISO editor can create a **separate copy** and change the ISO9660 Primary Volume Descriptor's 32-character volume label. The source ISO is not overwritten.

This is deliberately limited metadata editing. It does not currently add files, inject drivers, replace Windows setup files, rebuild UDF/Joliet structures, or create a bootable Windows installer. Windows installer ISOs are not generally made bootable by raw-writing them.

## Compatibility limits
- Windows 3.1 and Windows 95/98/ME commonly need DOS boot media, floppy images, or multi-disk setup.
- Windows 2000/XP/Vista/7/8/10 installer media generally needs file extraction and OS-specific boot setup; that workflow is not implemented yet.
- Raw writing is for images intended to be disk-written. Selecting an OS profile alone does not make an arbitrary ISO compatible.

## Safety and testing status
- USB access requires Android's permission prompt.
- The app re-reads capacity before destructive operations and asks for explicit confirmation naming the target device and size.
- Formatting and raw writing can destroy data on the selected card. Verify the reader and capacity carefully.
- The USB BOT backend and formatter have compiled in CI, but must still be tested against real card readers/cards before being considered hardware-validated. Do not assume every USB adapter implements BOT identically.

## Build
GitHub Actions builds a debug APK. Download the `CQFLASH-debug-apk` artifact from the repository's Actions page.

No ads, analytics, token system, or network permission is included.
