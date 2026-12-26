package com.pulsa.player.dj

/**
 * Macros de voz: um nome falado ("modo foco") dispara uma sequência de comandos que o
 * [DjCommander] já entende. O valor fica em texto nas preferências, no mesmo espírito de
 * [HotwordSample]: nenhum áudio é guardado, só as frases que o usuário escreveu.
 *
 * O gatilho exige prefixo explícito (`modo`, `macro`, `ativa`, `ativar`) para que um nome
 * escolhido pelo usuário não roube um comando embutido como "pausa" ou "toca".
 */
data class VoiceMacro(val name: String, val commands: List<String>)

object VoiceMacroCodec {

    const val MAX_MACROS = 12
    const val MAX_NAME_CHARS = 32
    const val MAX_COMMANDS = 4
    const val MAX_COMMAND_CHARS = 120
    const val STEP_DELAY_MS = 1800L

    private const val HEADER = "vm1|"
    private val TRIGGERS = listOf("modo ", "macro ", "ativa ", "ativar ")

    fun encode(macros: List<VoiceMacro>): String {
        if (macros.isEmpty()) return ""
        return HEADER + macros.take(MAX_MACROS).joinToString("\n") { macro ->
            val name = sanitize(macro.name).let { DjCommander.norm(it) }.take(MAX_NAME_CHARS)
            val cmds = macro.commands.map { sanitize(it).take(MAX_COMMAND_CHARS) }
                .filter { it.isNotEmpty() }
                .take(MAX_COMMANDS)
            (listOf(name) + cmds).joinToString("|")
        }
    }

    /** Nunca lança: um texto estragado vira lista vazia ou o que deu para salvar dele. */
    fun decode(raw: String): List<VoiceMacro> {
        if (!raw.startsWith(HEADER)) return emptyList()
        val out = ArrayList<VoiceMacro>()
        val names = HashSet<String>()
        for (line in raw.removePrefix(HEADER).lineSequence()) {
            if (out.size >= MAX_MACROS) break
            val parts = line.split('|').map { it.trim() }
            val name = parts.firstOrNull()?.let { DjCommander.norm(it) } ?: continue
            val commands = parts.drop(1).filter { it.isNotEmpty() }.take(MAX_COMMANDS)
            if (name.length < 3 || commands.isEmpty() || !names.add(name)) continue
            out.add(VoiceMacro(name, commands))
        }
        return out
    }

    fun add(raw: String, name: String, commandsText: String): List<VoiceMacro> {
        val cleanName = DjCommander.norm(sanitize(name)).take(MAX_NAME_CHARS)
        val commands = commandsText.lineSequence()
            .map { sanitize(it) }
            .filter { it.isNotEmpty() }
            .take(MAX_COMMANDS)
            .toList()
        if (cleanName.length < 3 || commands.isEmpty()) return decode(raw)
        val existing = decode(raw).filterNot { it.name == cleanName }
        return (existing + VoiceMacro(cleanName, commands)).takeLast(MAX_MACROS)
    }

    fun remove(raw: String, name: String): List<VoiceMacro> =
        decode(raw).filterNot { it.name == DjCommander.norm(sanitize(name)) }

    fun match(norm: String, macros: List<VoiceMacro>): VoiceMacro? {
        if (norm.isBlank() || macros.isEmpty()) return null
        val trigger = TRIGGERS.firstOrNull { norm.startsWith(it) } ?: return null
        val phrase = norm.removePrefix(trigger).trim()
            .replaceFirst(Regex("^(o |a |os |as |meu |minha )"), "").trim()
        if (phrase.isEmpty()) return null
        return macros.filter { macro ->
            phrase == macro.name || phrase.startsWith(macro.name + " ")
        }.maxByOrNull { it.name.length }
    }

    private fun sanitize(text: String): String =
        text.replace('|', ' ').replace(';', ' ').replace('\\', ' ').replace('\n', ' ')
            .replace('\r', ' ').replace('\t', ' ').trim()
}
