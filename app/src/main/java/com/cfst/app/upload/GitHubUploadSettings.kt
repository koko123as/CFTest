package com.cfst.app.upload

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 上传到 GitHub 仓库的设置，默认写入本项目的 results 分支，Token 用 Android Keystore 加密保存
 */
data class GitHubUploadSettings(
    val enabled: Boolean = false,
    val repo: String = DEFAULT_REPO,
    val branch: String = DEFAULT_BRANCH,
    val directory: String = "results",
    val token: String = ""
) {
    val isComplete: Boolean
        get() = repo.trim().matches(Regex("[\\w.-]+/[\\w.-]+")) && token.isNotBlank()

    companion object {
        const val DEFAULT_REPO = "koko123as/CFTest"
        const val DEFAULT_BRANCH = "results"

        private const val PREFS = "github_upload_secure"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_REPO = "repo"
        private const val KEY_BRANCH = "branch"
        private const val KEY_DIRECTORY = "directory"
        private const val KEY_TOKEN = "token"

        private fun prefs(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                PREFS,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }

        fun load(context: Context): GitHubUploadSettings {
            return try {
                val p = prefs(context)
                GitHubUploadSettings(
                    enabled = p.getBoolean(KEY_ENABLED, false),
                    repo = p.getString(KEY_REPO, DEFAULT_REPO) ?: DEFAULT_REPO,
                    branch = p.getString(KEY_BRANCH, DEFAULT_BRANCH) ?: DEFAULT_BRANCH,
                    directory = p.getString(KEY_DIRECTORY, "results") ?: "results",
                    token = p.getString(KEY_TOKEN, "") ?: ""
                )
            } catch (e: Exception) {
                GitHubUploadSettings()
            }
        }

        fun save(context: Context, settings: GitHubUploadSettings) {
            try {
                prefs(context).edit()
                    .putBoolean(KEY_ENABLED, settings.enabled)
                    .putString(KEY_REPO, settings.repo.trim())
                    .putString(KEY_BRANCH, settings.branch.trim())
                    .putString(KEY_DIRECTORY, settings.directory.trim().trim('/'))
                    .putString(KEY_TOKEN, settings.token.trim())
                    .apply()
            } catch (e: Exception) {
                // Keystore 不可用时放弃保存，避免明文落盘
            }
        }
    }
}
