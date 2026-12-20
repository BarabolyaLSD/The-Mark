package ua.lovanky.app.game

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.tasks.await
import ua.lovanky.app.BuildConfig
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class GamePlayer(val id: String, val name: String)

object GameRepository {
    private val ready = AtomicBoolean(false)
    private val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore

    fun isConfigured(): Boolean = BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
        BuildConfig.FIREBASE_APP_ID.isNotBlank() && BuildConfig.FIREBASE_PROJECT_ID.isNotBlank() &&
        BuildConfig.FIREBASE_SENDER_ID.isNotBlank()

    fun initialize(context: Context): Boolean {
        if (!isConfigured()) return false
        try {
            val options = FirebaseOptions.Builder()
                .setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                .build()
            val app = FirebaseApp.initializeApp(context, options) ?: FirebaseApp.getInstance()
            auth = FirebaseAuth.getInstance(app)
            db = FirebaseFirestore.getInstance(app)
            ready.set(true)
            return true
        } catch (_: Exception) { return false }
    }

    private suspend fun uid(): String {
        check(ready.get()) { "Firebase не налаштовано" }
        if (auth.currentUser == null) auth.signInAnonymously().await()
        return auth.currentUser?.uid ?: error("Не вдалося авторизувати гравця")
    }

    suspend fun createGame(nickname: String): String {
        val playerId = uid()
        repeat(12) {
            val code = buildString { repeat(6) { append(alphabet[SecureRandom().nextInt(alphabet.length)]) } }
            val ref = db.collection("games").document(code)
            val exists = ref.get().await().exists()
            if (!exists) {
                db.runTransaction { tx ->
                    tx.set(ref, mapOf("code" to code, "ownerUid" to playerId, "status" to "waiting",
                        "tagUid" to playerId, "previousTagUid" to "", "createdAt" to System.currentTimeMillis()))
                    tx.set(ref.collection("players").document(playerId), mapOf("name" to nickname.trim(),
                        "joinedAt" to System.currentTimeMillis()))
                }.await()
                return code
            }
        }
        error("Не вдалося створити унікальний код. Спробуйте ще раз.")
    }

    suspend fun joinGame(rawCode: String, nickname: String): String {
        val playerId = uid()
        val code = rawCode.trim().uppercase(Locale.ROOT)
        require(code.matches(Regex("[A-HJ-NP-Z2-9]{6}"))) { "Код має містити 6 символів" }
        val ref = db.collection("games").document(code)
        db.runTransaction { tx ->
            val game = tx.get(ref)
            check(game.exists()) { "Гру з таким кодом не знайдено" }
            check(game.getString("status") == "waiting") { "Гра вже розпочалася або завершена" }
            tx.set(ref.collection("players").document(playerId), mapOf("name" to nickname.trim(),
                "joinedAt" to System.currentTimeMillis()))
        }.await()
        return code
    }

    fun listenPlayers(code: String, onChange: (List<GamePlayer>) -> Unit, onError: (String) -> Unit): ListenerRegistration {
        return db.collection("games").document(code).collection("players")
            .addSnapshotListener { snapshot, error ->
                if (error != null) { onError(error.localizedMessage ?: "Помилка синхронізації"); return@addSnapshotListener }
                onChange(snapshot?.documents?.map { GamePlayer(it.id, it.getString("name") ?: "Гравець") } ?: emptyList())
            }
    }
}