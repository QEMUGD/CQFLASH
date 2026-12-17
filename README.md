# CQFLASH 0.2

CQFLASH is a free Android project for preparing bootable USB media for older and newer computers.

## OS families in the selector
- Windows 3.1 / DOS-based setup
- Windows 95 / 98 / ME
- Windows 2000 / XP
- Windows Vista
- Windows 7
- Windows 8 / 8.1
- Windows 10
- Linux distributions (Ubuntu, Mint, Debian, Fedora, and others)
- Android-x86
- FreeBSD
- Other ISO / IMG disk images

## Important: selected does not mean supported yet
The current app is a UI and USB-device-detection prototype. It does not format, partition, or write USB drives.

Different installers need different handling:
- Hybrid Linux, FreeBSD, and some Android-x86 images can often be written sector-by-sector.
- Windows Vista through Windows 10 installer ISOs commonly need file extraction, a compatible partition layout, and BIOS/UEFI boot files; raw-copying the ISO is not generally sufficient.
- Windows 3.1 and Windows 95/98/ME often use DOS boot disks, floppy images, CD layouts, or multi-disk setup and need special workflows.
- Windows 2000/XP installers also need their own BIOS boot preparation and may need storage drivers for older hardware.

## Planned write architecture
1. Inspect the selected image (size, partition table, filesystem, boot catalog, and known image signatures).
2. Recommend raw-image mode only for images verified as disk-write images.
3. Add a separate Windows/DOS installer preparation path for legacy installers.
4. Identify the exact USB drive and capacity before any destructive operation.
5. Require explicit confirmation, write with progress, flush data, and verify written data.

Android's public USB host API detects peripherals but does not automatically expose a USB stick as a raw block device. A real writer needs a carefully implemented and tested USB mass-storage backend (or an explicitly supported privileged/system integration). Until that exists, the format/write action stays disabled to prevent accidental data loss.

## Build
GitHub Actions can build the debug APK. Download the artifact from the repository's Actions page.

No ads, analytics, token system, or network permission is included.
