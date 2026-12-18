# CQFLASH 0.4.1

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

## ISO and driver inspection (new)

The Android app now includes:
- **Inspect ISO boot / beta status**: checks for an ISO9660 primary volume descriptor and an El Torito boot record, reads the boot catalog, checks its validation-entry checksum/signature bytes, and looks for the default x86 BIOS boot entry and boot-image LBA. It scans the first 64 MiB for common beta-expiration text clues. This is diagnostic only; it does not repair boot files or remove an expiration.
- **Import driver INF / ZIP**: scans up to 500 INF files and 5,000 ZIP entries, reports known CQ71/T410 hardware-ID matches, architecture-section clues (x86/AMD64), Windows-version section clues, and sample SYS/CAT/DLL payload filenames. This is still preliminary text analysis: it does not validate decorated INF sections, signatures, dependencies, or installability.
- The driver source browser remains restricted to Microsoft and laptop/component manufacturers. DriverPack.io and third-party driver bundles are excluded.

**Windows 7 Legacy BIOS installer creation:** the Android app can scan both ISO9660 and Joliet directory trees and use the view that actually contains the boot and install payloads, require the expected boot files, stage a non-file URI to private cache, format the selected card as FAT32/MBR, copy the complete file tree (including long file names), add GRLDR/MENU.LST, install the pinned GRUB4DOS MBR code, and read back written file data, directory data, FAT tables, and MBR. The menu starts Windows Boot Manager from the USB volume. It rejects multi-extent ISO files and files larger than FAT32's 4 GiB limit. This path is for Windows 7 standard ISO layouts and Legacy BIOS only; it does not yet create installers for other Windows versions or integrate drivers. The source ISO is not modified. Physical CQ71/T410 boot testing is still required.

## Trusted driver source catalog

The app includes a small curated source browser. It opens manufacturer or Microsoft pages only; it does not download or integrate binaries yet. DriverPack.io, bundled driver installers and third-party download mirrors are explicitly excluded.

Initial verified references:
- CQ71 Atheros AR9285: Microsoft Update Catalog package for Qualcomm Atheros AR9285 includes the exact PCI\VEN_168C&DEV_002B&SUBSYS_3040103C hardware ID. The surfaced package is AMD64 and therefore is not an XP/2000 x86 driver.
- T410 Intel SATA AHCI: Lenovo's Intel Rapid Storage package lists T410 and Windows XP SP3/Vista/Windows 7 32-bit. Exact controller ID must still be checked before use.
- T410 NVIDIA graphics: Lenovo's XP 32-bit package lists T410 discrete NVIDIA models including NVS 3100M and Quadro FX 880M. It does not apply to Intel-only graphics models.
- T410 Intel Wi-Fi: Lenovo's XP package lists T410 family and selected Intel Wi-Fi Link adapters. The installed WLAN card must be identified first.

Unknown CQ71 graphics/audio and T410 audio/WLAN variants remain marked for hardware-ID verification. Windows 2000 support is not assumed: a package for XP is not automatically compatible with Windows 2000.

Before any driver can be integrated, CQFLASH must inspect the package contents and INF hardware IDs, verify the Windows version and architecture, check the package signature where available, and distinguish boot-critical text-mode storage drivers from ordinary Plug and Play drivers. A catalog entry is a source lead, not a claim that integration is already implemented.

## ISO modification
The ISO editor can create a **separate copy** and change the ISO9660 Primary Volume Descriptor's 32-character volume label. The source ISO is not overwritten.

This is deliberately limited metadata editing. It does not currently add files, inject drivers, replace Windows setup files, rebuild UDF/Joliet structures, or create a bootable Windows installer. Windows installer ISOs are not generally made bootable by raw-writing them.

## Compatibility limits
- Windows 3.1 and Windows 95/98/ME commonly need DOS boot media, floppy images, or multi-disk setup.
- Windows 7 has a dedicated file-based Legacy BIOS installer writer. Windows 2000/XP/Vista/8/8.1/10 still need separate OS-specific installer workflows.
- Raw writing is for images intended to be disk-written. Selecting an OS profile alone does not make an arbitrary ISO compatible.

## Safety and testing status
- USB access requires Android's permission prompt.
- The app re-reads capacity before destructive operations and asks for explicit confirmation naming the target device and size.
- Formatting and raw writing can destroy data on the selected card. Verify the reader and capacity carefully.
- The USB BOT backend, FAT32 installer writer and Android app compile in CI, but the Windows 7 installer has not yet been boot-tested on a CQ71, T410 or physical card reader. Treat a successful write as data verification, not proof that a particular BIOS will boot it. Do not assume every USB adapter implements BOT identically.

## Build
GitHub Actions builds a debug APK. Download the `CQFLASH-debug-apk` artifact from the repository's Actions page.

No ads, analytics or token system is included. Internet permission is used only by the optional HTTPS ISO downloader.


## Legacy BIOS bootloader installation

CQFLASH now packages GRUB4DOS 0.4.6a Legacy BIOS files during the APK build and includes an **INSTALL LEGACY BIOS BOOTLOADER** action. On a CQFLASH FAT32 card, this action writes the GRLDR and MENU.LST files into the FAT32 root directory, then replaces the MBR boot-code bytes while preserving the partition table and disk signature. The write path reads back and verifies the files, directory entries, and MBR.

The upstream GRUB4DOS release is pinned in `.github/workflows/build-apk.yml`; see [boot/legacy-bios/README.md](boot/legacy-bios/README.md) for its source and GPL-2.0 licensing.

This can also be used independently to install GRUB4DOS. The dedicated Windows 7 creator prepares the complete setup folder tree before installing the same Legacy BIOS boot menu. XP/2000 still need their special two-stage USB setup layout and boot-critical storage-driver integration; Vista/8/8.1/10 do not yet have dedicated writers.


## Paste-link ISO downloads

The Android app has a **DOWNLOAD ISO FROM LINK** field. Paste a direct HTTPS `.iso` download URL, or an Archive.org item page (the app looks up the item's metadata and selects an ISO file). Downloads are saved in CQFLASH's private app storage, shown as the selected image, and checked for an ISO9660 primary volume descriptor before use. Progress is displayed while downloading, and incomplete files are removed after errors.

For other sites, paste the actual direct ISO download URL rather than the webpage address. A webpage, ZIP, or non-ISO response is rejected. Downloads are limited to 64 GB. CQFLASH does not certify that an ISO is safe, genuine, or bootable; use trusted sources and inspect the image before writing it. This downloader does not bypass login pages, ads, or access restrictions.
