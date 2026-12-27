# Band 1.0

Band is an independent Android application for Huawei Band 8. It is not affiliated with Huawei.
Copyright 2026 Band contributors. Distributed under GNU AGPL version 3 or later. See LICENSE.
Corresponding source and build instructions are distributed at https://github.com/codezyu/band.

## Gadgetbridge attribution

Gadgetbridge contributors, AGPL-3.0-or-later. Upstream release 0.95.1, commit
97d03b7809f8efe8be4dac9f37e7c70b3e3ef44b
https://codeberg.org/Freeyourgadget/Gadgetbridge/src/tag/0.95.1

Modified in December 2026. Original author and copyright notices retained in adapted Java sources.
In app/src/main/java/com/codezyu/band/wire, the packet, request, TLV, file, session and sequence types
come from Gadgetbridge devices/huawei, devices/huawei/packets and service/devices/huawei/requests.
CryptoUtils and GB include selected helpers from util/CryptoUtils, util/GB, util/CheckSums and
devices/huawei/HuaweiUtil. The port changes namespaces, reduces device and packet coverage,
removes framework dependencies and diagnostic output, and adapts authentication sequencing
to a local identity and coroutine transport. Request and PairIdentity provide the new adapter.

Kotlin Bluetooth sessions, capabilities, controls and file transfer follow the
HuaweiSupportProvider, HuaweiState, HuaweiFileDownloadManager, HuaweiUploadManager,
HuaweiFwHelper, HuaweiWatchfaceManager, AsynchronousResponse, HuaweiDataSyncFindDevice
and requests from that release. Rust record mappings follow FitnessData, GetSleepDataRequest,
HuaweiSampleProvider, HuaweiTruSleepParser and HuaweiTrueSleepSequenceDataParser. The user interface,
on-device store, interval merging, export flow and release client are specific to Band.

Additional source credits from the same release, including the utility methods combined in GB.java and the ported flows

- CheckSums — Copyright (C) 2015-2025 Andreas Shimokawa, Carsten Pfeiffer, Damien Gaignon, Daniele Gobbetti, José Rebelo, Petr Vaněk, vappster
- HuaweiUtil — Copyright (C) 2024 Damien Gaignon, José Rebelo
- HuaweiTruSleepParser, HuaweiFileDownloadManager — Copyright (C) 2024 Martin.JM
- HuaweiSampleProvider, GetSleepDataRequest, GetStepDataRequest, AsynchronousResponse — Copyright (C) 2024 Damien Gaignon, Martin.JM
- HuaweiSupportProvider — Copyright (C) 2024 Damien Gaignon, Martin.JM, Vitalii Tomin
- HuaweiUploadManager, HuaweiFwHelper, HuaweiWatchfaceManager — Copyright (C) 2024 Vitalii Tomin
- HuaweiDataSyncFindDevice — Copyright (C) 2025 Me7c7

Adapted upstream protocol fixtures in app/src/test retain their individual copyright notices.

The notification encoding in alerts/BandNotice.kt was adapted from Gadgetbridge
Notifications.java and SendNotificationRequest.java (Copyright 2024 Damien Gaignon, Martin.JM
and the upstream contributors). Only one-way application notifications are supported.

Weather transfer is adapted from Gadgetbridge 0.95.1 Weather.java, HuaweiWeatherManager.java
and the SendWeather requests (Copyright 2024 Martin.JM and upstream contributors).
The optional forecast data comes from Open-Meteo (https://open-meteo.com/) under
CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Band rounds temperatures
and maps WMO codes to watch icons.

The Spectrum watchface uses original artwork. Its offline build tool uses
Huawei Watchface Editor by 404foundOwO (MIT, https://github.com/404foundOwO/huawei-watchface-editor)
to package the design. The editor itself is not bundled in the application.

## Other software

The Enco R4 client was written for Band using the public OPPO wire-format notes and
model identifiers documented in QuickBuds v7.0.1 (https://github.com/spizganed/QuickBuds/blob/v7.0.1/docs/OPPO-PROTOCOL.md
and https://github.com/spizganed/QuickBuds/blob/v7.0.1/app/src/main/assets/models.json),
and the device capabilities listed by OppoPodsManager
(https://github.com/Zhaoyi-ya/OppoPodsManager/blob/main/Assets/Oplus/Data/DeviceModels.json).
No vendor firmware, audio or product images are bundled. OPPO and Enco identify the compatible earphones.

Gradle wrapper, AndroidX, Jetpack Compose, Kotlin and Material icons are distributed under
Apache-2.0. Rust dependencies are pinned in core/Cargo.lock. SQLite is in the public domain.
Android and Huawei product names identify compatible devices only.
