package com.pulsa.player.media

/**
 * Regras puras do "renomear arquivo" — fase 4 do plano de metadados.
 *
 * A sugestão é `Artista - Título.ext` com um nome que o sistema de arquivos (e o
 * scanner do MediaStore) aceita de verdade: sem caracteres inválidos, sem controle,
 * sem espaço dobrado e com teto de tamanho. A escrita no MediaStore (`DISPLAY_NAME`)
 * é do `MusicEditor` — aqui só se decide que nome vale sugerir e o que o que o
 * usuário digita vira. A decisão mora fora do Android de propósito: sanitização é
 * a parte que quebra calada em aparelho, e é a parte testável.
 */
object FileNamer {

    /** Teto do nome completo (com extensão) — generoso, mas não estoura a lista do scanner. */
    const val MAX_NAME = 120

    /** Caracteres que Windows/Android/scanner engolem — desaparecem, não viram espaço. */
    private val INVALID = setOf('\\', '/', ':', '*', '?', '"', '<', '>', '|')

    /**
     * O que sobra de [raw]: caracteres inválidos e de controle (< 32) desaparecem,
     * espaços dobrados colapsam e as bordas (espaços e pontos) caem.
     */
    fun sanitize(raw: String): String {
        val sb = StringBuilder(raw.length)
        var lastSpace = false
        for (ch in raw) {
            if (ch in INVALID || ch.code < 32) continue
            if (ch == ' ') {
                if (!lastSpace && sb.isNotEmpty()) sb.append(ch)
                lastSpace = true
            } else {
                sb.append(ch)
                lastSpace = false
            }
        }
        return sb.toString().trim(' ', '.')
    }

    /**
     * A base sugerida: `Artista - Título`, caindo para o que existir dos dois.
     * Sem nenhum dos dois (ou com tudo desaparecendo na sanitização) volta `null` —
     * sem base não há sugestão, e o diálogo abre vazio para quem quiser digitar.
     */
    fun baseOf(title: String, artist: String): String? {
        val t = sanitize(title)
        val a = sanitize(artist)
        val base = when {
            a.isNotBlank() && t.isNotBlank() -> "$a - $t"
            t.isNotBlank() -> t
            a.isNotBlank() -> a
            else -> null
        }
        return base?.takeIf { it.isNotBlank() }
    }

    /** Sugestão completa: base + extensão original, com o total cortado em [MAX_NAME]. */
    fun proposedName(title: String, artist: String, extension: String): String? {
        val base = baseOf(title, artist) ?: return null
        return withExtension(base, extension)
    }

    /**
     * O que o que o usuário digitou vira: sanitiza, descarta a extensão que ele
     * escreveu (a extensão original é a que mantém o scanner sã — trocar a extensão
     * não é renomear, é trocar de arquivo), corta no teto e devolve com a extensão.
     * Nome vazio → `null` (o diálogo mostra o erro, não fecha calado).
     */
    fun finalName(raw: String, extension: String): String? {
        val clean = sanitize(raw)
        if (clean.isBlank()) return null
        val base = clean.substringBeforeLast('.', clean)
        return withExtension(base, extension)
    }

    private fun withExtension(base: String, extension: String): String {
        val ext = extension.trim().trimStart('.')
        val clean = base.trim()
        if (ext.isEmpty()) return clean.take(MAX_NAME)
        val room = MAX_NAME - ext.length - 1
        // Cortar para menos de 8 caracteres de nome não é poda, é mutilação: com uma
        // extensão anômala, o teto cede em vez de entregar um nome sem sentido.
        val cut = if (room >= 8 && clean.length > room) clean.substring(0, room).trimEnd() else clean
        return "$cut.$ext"
    }

    /**
     * Extensão do arquivo do caminho (sem ponto), "" se não houver. O último
     * segmento primeiro: um diretório com ponto ("M.V/") não pode entregar
     * "V/a" como extensão.
     */
    fun extensionOf(path: String): String {
        val file = path.substringAfterLast('/')
        return file.substringAfterLast('.', "")
    }

    /**
     * Se [path] é arquivo no aparelho (e não stream/rádio/podcast/vídeo). Só o que
     * começa com "/" e tem extensão entra: renomear `DISPLAY_NAME` de item remoto
     * não renomeia arquivo nenhum, e dizer isso é mais honesto que falhar calado.
     */
    fun isLocalFilePath(path: String): Boolean =
        path.startsWith("/") && path.substringAfterLast('/').contains('.')

    /**
     * O arquivo já tem esse nome? A sugestão é `Artista - Título.ext` e, quando a faixa
     * não tem tag de artista, a base vem do próprio nome do arquivo — a sugestão pode sair
     * igual ao nome atual. Medido em 01/01/2027 no Redmi 14C (HyperOS): um MP3 do WhatsApp
     * sem tag de artista abriu o diálogo com o nome que ele já tinha, o `update` voltou
     * "linhas afetadas" e o app prometeu "renomeado" para um arquivo que não mudou. A
     * comparação é pura de propósito: é a decisão, e a decisão se testa sem aparelho.
     */
    fun isSameName(path: String, name: String): Boolean =
        path.substringAfterLast('/') == name

    /**
     * O caminho que o arquivo terá depois de renomear para [name]: o renomear do MediaStore
     * troca o nome dentro do mesmo diretório, então é o caminho que o rescan precisa receber
     * (o velho já não existe) e o que a conferência no disco procura.
     */
    fun pathAfterRename(path: String, name: String): String {
        val dir = path.substringBeforeLast('/', "")
        return if (dir.isEmpty()) name else "$dir/$name"
    }

    /**
     * O título da linha é o que o scanner deriva do nome do arquivo? Sem tag de título o
     * MediaStore guarda o nome sem extensão, e é esse caso que o renomear pode reescrever —
     * título que veio de tag não é do app, é da música, e rescan é que mexe nele.
     */
    fun tituloDerivaDoNome(title: String?, fileNameStem: String): Boolean =
        title.isNullOrBlank() || title == fileNameStem

    /** O nome do arquivo sem a extensão — é o que o scanner usa de título quando não há tag. */
    fun stemOf(path: String): String =
        path.substringAfterLast('/').substringBeforeLast('.')
}
