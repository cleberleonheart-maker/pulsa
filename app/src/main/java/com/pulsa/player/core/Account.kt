package com.pulsa.player.core

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Account {
    private const val PREFS = "pulsa_account"
    private const val USER_ID_MAX = 24
    private const val PASSWORD_ITERATIONS = 600_000
    private const val PASSWORD_SALT_BYTES = 16

    fun hasAccount(context: Context): Boolean {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString("hash", null) != null
    }

    fun identifier(context: Context): String? {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("identifier", null)
    }

    /** ID escolhido pela pessoa no cadastro (ex.: "cleber"). Vazio = sem ID. */
    fun userId(context: Context): String? {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("user_id", null)
    }

    /**
     * UUID unico da conta, gerado no cadastro e persistido. Diferente do `user_id` (rotulo
     * humano, opcional e trocavel), este nao muda e nao depende do aparelho -- e a chave
     * usada para registrar a conta no servidor.
     */
    fun accountId(context: Context): String {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.getString("account_id", null)?.let { return it }
        val id = UUID.randomUUID().toString()
        p.edit().putString("account_id", id).apply()
        return id
    }

    /** Marca que o servidor confirmou o registro desta conta (posto quando /register responde ok). */
    fun markRegistered(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean("registered", true).apply()
    }

    /**
     * Conta local existe mas o servidor nunca confirmou o registro: acontece quando o
     * cadastro foi feito com o servidor fora. Na proxima abertura do app o registro e
     * reenviado.
     */
    fun needsServerRegister(context: Context): Boolean {
        if (!hasAccount(context) || isGuest(context)) return false
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !p.getBoolean("registered", false)
    }

    /** Normaliza o ID: sem espaco, sem "@" na frente, limitado ao tamanho maximo. */
    fun sanitizeUserId(raw: String?): String {
        return (raw ?: "").trim().removePrefix("@").trim().take(USER_ID_MAX)
    }

    /**
     * ID valido: 3 a 24 caracteres, comeca por letra/numero e aceita ponto, hifen e underline.
     * Obrigatorio no cadastro.
     */
    fun isUserIdValid(userId: String): Boolean {
        return sanitizeUserId(userId).matches(Regex("^[A-Za-z0-9][A-Za-z0-9._-]{2,23}$"))
    }

    /**
     * Cria a conta local e devolve o UUID da conta. O `userId` e obrigatorio: sem rotulo
     * humano a conta fica identificada so pelo aparelho, o que quebra o painel do admin.
     */
    fun create(context: Context, identifier: String, password: String, userId: String): String {
        val salt = ByteArray(PASSWORD_SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val saltHex = salt.toHex()
        val hash = AccountPasswordHash.create(password, salt, PASSWORD_ITERATIONS)
        val clean = sanitizeUserId(userId)
        require(clean.isNotEmpty()) { "userId obrigatorio no cadastro" }
        val accountId = UUID.randomUUID().toString()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("identifier", identifier)
            .putString("salt", saltHex)
            .putString("hash", hash)
            .putString("user_id", clean)
            .putString("account_id", accountId)
            .putBoolean("logged_in", false)
            .apply()
        return accountId
    }

    /**
     * Rotulo de fallback para fluxos sem campo de ID (ex.: login com Google): usa a parte
     * local do e-mail, sanitizada; se sobrar menos que o minimo, completa com aleatorio.
     */
    fun defaultUserId(identifier: String): String {
        val base = sanitizeUserId(identifier.substringBefore('@').substringBefore(' '))
        val filled = if (base.length < 3) {
            base + UUID.randomUUID().toString().replace("-", "").take(3)
        } else base
        return sanitizeUserId(filled)
    }

    fun verify(context: Context, identifier: String, password: String): Boolean {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storedIdentifier = p.getString("identifier", null) ?: return false
        if (!storedIdentifier.equals(identifier, ignoreCase = true)) return false
        val saltHex = p.getString("salt", "") ?: ""
        val expected = p.getString("hash", null) ?: return false
        val modern = AccountPasswordHash.matches(password, expected)
        if (modern != null) return modern
        val actual = sha256Hex(saltHex + password).toByteArray(Charsets.UTF_8)
        val stored = expected.toByteArray(Charsets.UTF_8)
        val verified = MessageDigest.isEqual(actual, stored)
        if (verified) {
            val salt = ByteArray(PASSWORD_SALT_BYTES).also { SecureRandom().nextBytes(it) }
            p.edit()
                .putString("salt", salt.toHex())
                .putString("hash", AccountPasswordHash.create(password, salt, PASSWORD_ITERATIONS))
                .apply()
        }
        return verified
    }

    fun setLoggedIn(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean("logged_in", value).apply()
    }

    fun loggedIn(context: Context): Boolean {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("logged_in", false)
    }

    fun enterGuest(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("logged_in", true)
            .putBoolean("guest", true)
            .apply()
    }

    fun enterAccount(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean("guest", false).apply()
    }

    fun isGuest(context: Context): Boolean {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("guest", false)
    }

    fun reset(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    fun looksLikeEmail(identifier: String): Boolean {
        return identifier.matches(Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"))
    }

    fun setProvider(context: Context, provider: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("provider", provider).apply()
    }

    fun provider(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("provider", "") ?: ""

    fun looksLikePhone(identifier: String): Boolean {
        return identifier.length in 7..15 && identifier.all { it.isDigit() }
    }

    fun isIdentifierValid(identifier: String): Boolean {
        return looksLikeEmail(identifier) || looksLikePhone(identifier)
    }

    private fun sha256Hex(input: String): String {
        return MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}

internal object AccountPasswordHash {
    private const val ALGORITHM = "pbkdf2-sha256"
    private const val MAC_ALGORITHM = "HmacSHA256"
    private const val MIN_ITERATIONS = 1_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val KEY_BYTES = 32
    private const val SALT_HEX_LENGTH = 32
    private const val HASH_HEX_LENGTH = 64

    fun create(password: String, salt: ByteArray, iterations: Int): String {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS)
        require(salt.size == SALT_HEX_LENGTH / 2)
        val hash = derive(password, salt, iterations, KEY_BYTES)
        return listOf(ALGORITHM, iterations.toString(), salt.toHex(), hash.toHex()).joinToString("\$")
    }

    fun matches(password: String, encoded: String): Boolean? {
        val parts = encoded.split('$')
        if (parts.size != 4 || parts[0] != ALGORITHM) return null
        val iterations = parts[1].toIntOrNull() ?: return false
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) return false
        val salt = parts[2].fromHex() ?: return false
        val expected = parts[3].fromHex() ?: return false
        if (salt.size != SALT_HEX_LENGTH / 2 || expected.size != HASH_HEX_LENGTH / 2) return false
        val actual = derive(password, salt, iterations, KEY_BYTES)
        return MessageDigest.isEqual(actual, expected)
    }

    internal fun derive(
        password: String,
        salt: ByteArray,
        iterations: Int,
        keyLength: Int
    ): ByteArray {
        require(iterations > 0)
        require(keyLength > 0)
        val mac = Mac.getInstance(MAC_ALGORITHM)
        mac.init(SecretKeySpec(password.toByteArray(Charsets.UTF_8), MAC_ALGORITHM))
        val macLength = mac.macLength
        val blocks = (keyLength + macLength - 1) / macLength
        val output = ByteArray(keyLength)
        for (blockIndex in 1..blocks) {
            mac.reset()
            mac.update(salt)
            mac.update(
                byteArrayOf(
                    (blockIndex ushr 24).toByte(),
                    (blockIndex ushr 16).toByte(),
                    (blockIndex ushr 8).toByte(),
                    blockIndex.toByte()
                )
            )
            var previous = mac.doFinal()
            val block = previous.copyOf()
            for (iteration in 1 until iterations) {
                previous = mac.doFinal(previous)
                for (index in block.indices) {
                    block[index] = (block[index].toInt() xor previous[index].toInt()).toByte()
                }
            }
            val offset = (blockIndex - 1) * macLength
            val length = minOf(macLength, output.size - offset)
            System.arraycopy(block, 0, output, offset, length)
        }
        return output
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

private fun String.fromHex(): ByteArray? {
    if (length % 2 != 0) return null
    val output = ByteArray(length / 2)
    for (index in output.indices) {
        val value = substring(index * 2, index * 2 + 2).toIntOrNull(16) ?: return null
        output[index] = value.toByte()
    }
    return output
}
