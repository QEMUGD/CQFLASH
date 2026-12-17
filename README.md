# CQFLASH 0.1

Native Android/Kotlin starter project for a Windows USB preparation utility aimed at:
- HP Compaq Presario CQ71 (Legacy BIOS)
- Lenovo ThinkPad T410 (Legacy BIOS)

## Included
- Native Android Activity UI
- ISO file picker using Android Storage Access Framework
- Basic USB host-device detection using UsbManager
- CQ71 and T410 target presets
- Explicit safety notice: no USB writing or formatting is performed

## Important limitation
This is a UI and device-detection prototype, not a functioning USB flasher. Android's public USB host APIs do not generally grant raw block-device access needed to repartition a USB drive and write a BIOS boot sector. A safe, reliable writer backend must be designed and tested separately. Do not claim a drive is bootable until that backend has been implemented and verified on real hardware.

## Build
The GitHub Actions workflow builds a debug APK on pushes to main and can also be started manually. Download the APK from the workflow run's Artifacts section.

- compileSdk: 35
- minSdk: 26
- Kotlin: 2.0.20
- Android Gradle Plugin: 8.6.1

No ads, analytics, token system, network permissions, or external SDKs are included.
