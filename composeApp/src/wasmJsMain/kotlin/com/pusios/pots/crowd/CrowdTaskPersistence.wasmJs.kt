package com.pusios.pots.crowd

import com.pusios.pots.data.AppSettings

actual fun createCrowdTaskPersistence(appSettings: AppSettings): CrowdTaskPersistence = SettingsCrowdTaskPersistence(appSettings)
