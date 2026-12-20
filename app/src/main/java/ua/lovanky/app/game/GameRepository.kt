package ua.lovanky.app.game

import android.content.Context
import java.security.SecureRandom
import java.util.Locale
import android.content.Intent

object GameRepository {
    private const val PREFS = "lovanky_local"
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private fun localized(context: Context, uk: String, en: String, pl: String): String =
        when (language(context)) { "en" -> en; "pl" -> pl; else -> uk }
    fun playerId(context: Context): String = prefs(context).getString("player_id", null)
        ?: java.util.UUID.randomUUID().toString().also { prefs(context).edit().putString("player_id", it).apply() }
    fun createGame(context: Context, nickname: String): String {
        require(nickname.isNotBlank()) { localized(context, "Вкажи ім’я гравця", "Enter a player name", "Wpisz nazwę gracza") }
        val code = buildString { repeat(6) { append(ALPHABET[SecureRandom().nextInt(ALPHABET.length)]) } }
        prefs(context).edit().putString("session_code", code).putString("player_name", nickname.trim())
            .putString("tag_owner", playerId(context)).putString("previous_tag_owner", "").putInt("received_tag_count", 0)
            .remove("last_transfer_at").remove("previous_transfer_session_code").apply()
        return code
    }
    fun joinGame(context: Context, code: String, nickname: String): String {
        val normalized = code.trim().uppercase(Locale.ROOT)
        require(normalized.matches(Regex("[A-HJ-NP-Z2-9]{6}"))) { localized(context, "Код має містити 6 символів", "The code must contain 6 characters", "Kod musi mieć 6 znaków") }
        require(nickname.isNotBlank()) { "Вкажи ім’я гравця" }
        prefs(context).edit().putString("session_code", normalized).putString("player_name", nickname.trim()).putString("tag_owner", "").putString("previous_tag_owner", "").putInt("received_tag_count", 0)
            .remove("last_transfer_at").remove("previous_transfer_session_code").apply()
        return normalized
    }
    fun currentCode(context: Context) = prefs(context).getString("session_code", "") ?: ""
    fun currentName(context: Context) = prefs(context).getString("player_name", "") ?: ""
    fun language(context: Context): String = prefs(context).getString("language", "uk") ?: "uk"
    fun saveLanguage(context: Context, language: String) { prefs(context).edit().putString("language", language).apply() }
    fun receivedTagCount(context: Context): Int = prefs(context).getInt("received_tag_count", 0)
    fun recordReceivedTag(context: Context) { prefs(context).edit().putInt("received_tag_count", receivedTagCount(context) + 1).apply() }
    fun currentAvatar(context: Context) = prefs(context).getString("player_avatar", "🐺") ?: "🐺"
    fun saveProfile(context: Context, nickname: String, avatar: String) {
        prefs(context).edit().putString("player_name", nickname.trim()).putString("player_avatar", avatar).apply()
    }
    fun isTagHolder(context: Context): Boolean = prefs(context).getString("tag_owner", "") == playerId(context)
    fun tagOwnerId(context: Context): String = prefs(context).getString("tag_owner", "") ?: ""
    fun isRecentPreviousHolder(context: Context, candidateId: String): Boolean {
        val p = prefs(context)
        val previous = p.getString("previous_tag_owner", "") ?: ""
        val transferredAt = p.getLong("last_transfer_at", 0L)
        val transferSession = p.getString("previous_transfer_session_code", "") ?: ""
        val currentSession = p.getString("session_code", "") ?: ""
        return candidateId.isNotBlank() && candidateId == previous && currentSession.isNotBlank() &&
            transferSession == currentSession && System.currentTimeMillis() - transferredAt < 300_000L
    }
    fun cooldownRemainingMs(context: Context): Long {
        val p = prefs(context)
        if ((p.getString("previous_tag_owner", "") ?: "") != playerId(context)) return 0L
        val transferSession = p.getString("previous_transfer_session_code", "") ?: ""
        if (transferSession != currentCode(context)) return 0L
        val elapsed = System.currentTimeMillis() - p.getLong("last_transfer_at", 0L)
        return (300_000L - elapsed).coerceAtLeast(0L)
    }
    fun syncTagOwner(context: Context, ownerId: String) {
        if (ownerId.isBlank()) return
        prefs(context).edit().putString("tag_owner", ownerId).apply()
        context.sendBroadcast(Intent("ua.lovanky.app.TAG_STATE_CHANGED").setPackage(context.packageName))
    }
    fun setTagOwner(context: Context, ownerId: String, previousOwnerId: String = "") {
        val p = prefs(context)
        p.edit().putString("tag_owner", ownerId).putString("previous_tag_owner", previousOwnerId)
            .putString("previous_transfer_session_code", p.getString("session_code", "") ?: "")
            .putLong("last_transfer_at", System.currentTimeMillis()).apply()
        context.sendBroadcast(Intent("ua.lovanky.app.TAG_STATE_CHANGED").setPackage(context.packageName))
    }
    fun transferTag(context: Context, fromId: String, toId: String): Boolean {
        val p = prefs(context)
        if (fromId.isBlank() || toId.isBlank() || fromId == toId) return false
        synchronized(this) {
            if ((p.getString("tag_owner", "") ?: "") != fromId) return false
            p.edit().putString("tag_owner", toId).putString("previous_tag_owner", fromId)
                .putString("previous_transfer_session_code", p.getString("session_code", "") ?: "")
                .putLong("last_transfer_at", System.currentTimeMillis()).apply()
        }
        context.sendBroadcast(Intent("ua.lovanky.app.TAG_STATE_CHANGED").setPackage(context.packageName))
        return true
    }
    fun clear(context: Context) { prefs(context).edit().remove("session_code").remove("tag_owner")
        .remove("previous_tag_owner").remove("last_transfer_at").remove("previous_transfer_session_code").remove("received_tag_count").apply() }
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}