package com.medstock.pro.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.medstock.pro.data.model.StoreProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "medstock_settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val STORE_NAME = stringPreferencesKey("store_name")
        val ADDRESS = stringPreferencesKey("address")
        val PHONE = stringPreferencesKey("phone")
        val GSTIN = stringPreferencesKey("gstin")
        val DL_NO = stringPreferencesKey("drug_license_no")
        val INV_PREFIX = stringPreferencesKey("invoice_prefix")
        val DEFAULT_GST = doublePreferencesKey("default_gst")
        val EXPIRY_DAYS = intPreferencesKey("expiry_alert_days")
        val NEXT_SEQ = intPreferencesKey("next_invoice_seq")
        val UPI_ID = stringPreferencesKey("upi_id")
        val DEMO_LOADED = booleanPreferencesKey("demo_loaded")
        val INITIALIZED = booleanPreferencesKey("initialized_once")
        val PROMISE_ORDERS_JSON = stringPreferencesKey("promise_orders_json")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
    }

    val geminiApiKeyFlow: Flow<String> = context.dataStore.data.map { p ->
        p[Keys.GEMINI_API_KEY].orEmpty()
    }

    suspend fun getGeminiApiKey(): String = geminiApiKeyFlow.first()

    suspend fun saveGeminiApiKey(key: String) {
        context.dataStore.edit { p ->
            p[Keys.GEMINI_API_KEY] = key.trim()
        }
    }

    val promiseOrdersJsonFlow: Flow<String> = context.dataStore.data.map { p ->
        p[Keys.PROMISE_ORDERS_JSON].orEmpty()
    }

    suspend fun savePromiseOrdersJson(json: String) {
        context.dataStore.edit { p ->
            p[Keys.PROMISE_ORDERS_JSON] = json
        }
    }

    val storeProfileFlow: Flow<StoreProfile> = context.dataStore.data.map { p ->
        StoreProfile(
            storeName = p[Keys.STORE_NAME] ?: "Arogya Medical & Chemist",
            address = p[Keys.ADDRESS] ?: "14, MG Road, Bengaluru 560001",
            phone = p[Keys.PHONE] ?: "9876543210",
            gstin = p[Keys.GSTIN] ?: "29ABCDE1234F1Z5",
            drugLicenseNo = p[Keys.DL_NO] ?: "KA-BG-20B-10421 / 21B-10422",
            invoicePrefix = p[Keys.INV_PREFIX] ?: "MSP",
            defaultGstPercent = p[Keys.DEFAULT_GST] ?: 12.0,
            expiryAlertDays = p[Keys.EXPIRY_DAYS] ?: 60,
            nextInvoiceSeq = p[Keys.NEXT_SEQ] ?: 1001,
            upiId = p[Keys.UPI_ID] ?: "",
            isDemoDataLoaded = p[Keys.DEMO_LOADED] ?: false
        )
    }

    suspend fun getStoreProfile(): StoreProfile = storeProfileFlow.first()

    suspend fun updateStoreProfile(profile: StoreProfile) {
        context.dataStore.edit { p ->
            p[Keys.STORE_NAME] = profile.storeName.trim().ifBlank { "My Medical Store" }
            p[Keys.ADDRESS] = profile.address.trim()
            p[Keys.PHONE] = profile.phone.trim()
            p[Keys.GSTIN] = profile.gstin.trim().uppercase()
            p[Keys.DL_NO] = profile.drugLicenseNo.trim().uppercase()
            p[Keys.INV_PREFIX] = profile.invoicePrefix.trim().uppercase().ifBlank { "MSP" }
            p[Keys.DEFAULT_GST] = profile.defaultGstPercent
            p[Keys.EXPIRY_DAYS] = profile.expiryAlertDays.coerceIn(7, 365)
            p[Keys.NEXT_SEQ] = profile.nextInvoiceSeq.coerceAtLeast(1)
            p[Keys.UPI_ID] = profile.upiId.trim()
            p[Keys.DEMO_LOADED] = profile.isDemoDataLoaded
        }
    }

    suspend fun allocateNextInvoiceNumber(): String {
        var result = ""
        context.dataStore.edit { p ->
            val prefix = p[Keys.INV_PREFIX] ?: "MSP"
            val seq = p[Keys.NEXT_SEQ] ?: 1001
            result = "$prefix-$seq"
            p[Keys.NEXT_SEQ] = seq + 1
        }
        return result
    }

    suspend fun isInitializedOnce(): Boolean = context.dataStore.data.first()[Keys.INITIALIZED] ?: false

    suspend fun setDemoStatus(loaded: Boolean, initialized: Boolean = true) {
        context.dataStore.edit { p ->
            p[Keys.DEMO_LOADED] = loaded
            p[Keys.INITIALIZED] = initialized
        }
    }
}
