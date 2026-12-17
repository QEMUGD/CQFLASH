package com.cqflash.app

/**
 * Curated driver references. These are source records, not downloaded driver binaries.
 * A driver is only eligible for ISO integration after its INF hardware IDs, OS,
 * architecture, package signature and installation mode have been checked.
 */
data class DriverSource(
    val device: String,
    val target: String,
    val operatingSystems: String,
    val sourceName: String,
    val url: String,
    val hardwareIds: String,
    val status: String
)

object DriverCatalog {
    val sources = listOf(
        DriverSource(
            device = "Atheros AR9285 Wi-Fi",
            target = "HP Compaq Presario CQ71",
            operatingSystems = "Windows 8 / 8.1 (x64)",
            sourceName = "Microsoft Update Catalog — Qualcomm Atheros",
            url = "https://www.catalog.update.microsoft.com/ScopedViewInline.aspx?updateid=82d31593-1ec0-42c1-853a-2d6e816f186c",
            hardwareIds = "PCI\\VEN_168C&DEV_002B&SUBSYS_3040103C",
            status = "Exact CQ71 subsystem ID match; package architecture is AMD64."
        ),
        DriverSource(
            device = "Atheros AR9285 Wi-Fi",
            target = "HP Compaq Presario CQ71",
            operatingSystems = "Windows 7 / 8 / 8.1 (x86)",
            sourceName = "Microsoft Update Catalog — Qualcomm Atheros",
            url = "https://www.catalog.update.microsoft.com/ScopedViewInline.aspx?updateid=f028c310-3fe8-43d2-bba8-575613cef739",
            hardwareIds = "PCI\\VEN_168C&DEV_002B (verify SUBSYS in INF)",
            status = "x86 catalog package; exact CQ71 subsystem match must be confirmed from the downloaded INF."
        ),
        DriverSource(
            device = "Intel SATA AHCI storage",
            target = "Lenovo ThinkPad T410",
            operatingSystems = "Windows XP SP3 / Vista / Windows 7 (32-bit)",
            sourceName = "Lenovo Support — Intel Rapid Storage Technology",
            url = "https://support.lenovo.com/ie/en/downloads/ds014958-intel-rapid-storage-technology-driver-windows-7-32-bit-vista-32-bit-xp-thinkpad",
            hardwareIds = "Intel 5 Series / Mobile Express SATA AHCI controllers (verify exact controller ID)",
            status = "Official Lenovo package; XP SP3/Vista/7 32-bit. Not Windows 2000."
        ),
        DriverSource(
            device = "NVIDIA Quadro / NVS graphics",
            target = "Lenovo ThinkPad T410 (discrete NVIDIA models only)",
            operatingSystems = "Windows XP SP3 (32-bit)",
            sourceName = "Lenovo Support — NVIDIA Display Driver",
            url = "https://support.lenovo.com/us/en/downloads/ds002595-nvidia-display-driver-for-windows-xp-thinkpad",
            hardwareIds = "NVIDIA Quadro FX 880M / NVS 3100M / FX 2800M / FX 3800M",
            status = "Official Lenovo package. Only applies to matching discrete-GPU configurations."
        ),
        DriverSource(
            device = "Intel Wi-Fi",
            target = "Lenovo ThinkPad T410 (Intel WLAN variants)",
            operatingSystems = "Windows XP SP2/SP3 (32-bit)",
            sourceName = "Lenovo Support — Intel Wireless LAN",
            url = "https://pcsupport.lenovo.com/in/en/products/laptops-and-netbooks/thinkpad-t-series-laptops/thinkpad-t420/downloads/ds015011-intel-wireless-lan-bg-abg-abgn-for-windows-xp-thinkpad",
            hardwareIds = "Intel WiFi Link 1000 / 6200 / 6300 (verify installed adapter)",
            status = "Lenovo page lists T410 family; only for matching Intel WLAN cards."
        )
    )
}
