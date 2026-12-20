package com.mca.rho

import android.content.Context
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.security.crypto.MasterKeys

class AndroidLocalStorage(private val context: Context) {

    private val masterKeyAlias = MasterKey.Builder(context).setKeyGenParameterSpec(MasterKeys.AES256_GCM_SPEC).build()

    fun saveAppState(appState: Int) {

        Log.d("LOCAL STORAGE","APP STATE SAVED")

        val sharedPreferences = EncryptedSharedPreferences.create(
            context,
            "appPrefs",
            masterKeyAlias,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        sharedPreferences.edit()
            .putInt("appState", appState)
            .apply()

    }

    fun savePassword(password: String) {

        Log.d("LOCAL STORAGE","PASSWORD SAVED")

        val sharedPreferences = EncryptedSharedPreferences.create(
            context,
            "appPassword",
            masterKeyAlias,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        sharedPreferences.edit()
            .putString("password", password)
            .apply()

    }

    fun getAppState(): Int {

        val sharedPreferences = EncryptedSharedPreferences.create(
            context,
            "appPrefs",
            masterKeyAlias,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        return sharedPreferences.getInt("appState", 0)

    }

    fun getPassword(): String? {

        val sharedPreferences = EncryptedSharedPreferences.create(
            context,
            "appPassword",
            masterKeyAlias,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        return sharedPreferences.getString("password", null)

    }

}



