package com.medstock.pro

import android.app.Application
import com.medstock.pro.data.local.AppDatabase
import com.medstock.pro.data.repository.CatalogueRepository
import com.medstock.pro.data.repository.PharmacyRepository
import com.medstock.pro.data.repository.SettingsRepository

class MedStockApp : Application() {
    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    val pharmacyRepository: PharmacyRepository by lazy {
        PharmacyRepository(this, database, settingsRepository)
    }
    val catalogueRepository: CatalogueRepository by lazy {
        CatalogueRepository(this, database, pharmacyRepository)
    }
}
