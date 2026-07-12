package voice.core.sync.webdav

public object WebDavParser {
    public data class ParsedEntry(
        val href: String,
        val name: String,
        val isDirectory: Boolean,
        val length: Long,
        val lastModified: Long,
    )

    public fun parse(xml: String, baseUrl: String): List<ParsedEntry> {
        val results = mutableListOf<ParsedEntry>()
        var i = 0
        val responseRegex = Regex("""<(?:D:|d:)?response.*?>(.*?)</(?:D:|d:)?response>""", RegexOption.DOT_MATCHES_ALL)
        val hrefRegex = Regex("""<(?:D:|d:)?href>(.*?)</(?:D:|d:)?href>""")
        val displaynameRegex = Regex("""<(?:D:|d:)?displayname>(.*?)</(?:D:|d:)?displayname>""")
        val collectionRegex = Regex("""<(?:D:|d:)?collection\s*/?>""")
        val contentLengthRegex = Regex("""<(?:D:|d:)?getcontentlength>(.*?)</(?:D:|d:)?getcontentlength>""")
        val lastModifiedRegex = Regex("""<(?:D:|d:)?getlastmodified>(.*?)</(?:D:|d:)?getlastmodified>""")

        for (match in responseRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val href = hrefRegex.find(block)?.groupValues?.get(1) ?: continue
            val fullHref = if (href.startsWith("http")) href else "${baseUrl.trimEnd('/')}${if (href.startsWith("/")) href else "/$href"}"
            val name = displaynameRegex.find(block)?.groupValues?.get(1) ?: fullHref.trimEnd('/').substringAfterLast('/')
            val isDirectory = collectionRegex.containsMatchIn(block)
            val length = contentLengthRegex.find(block)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val lastModified = parseHttpDate(lastModifiedRegex.find(block)?.groupValues?.get(1))
            results.add(ParsedEntry(fullHref, name, isDirectory, length, lastModified))
        }
        return results
    }

    private fun parseHttpDate(dateStr: String?): Long {
        if (dateStr.isNullOrBlank()) return 0L
        return try {
            java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", java.util.Locale.US)
                .also { it.timeZone = java.util.TimeZone.getTimeZone("GMT") }
                .parse(dateStr)?.time ?: 0L
        } catch (e: Exception) {
            try {
                java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US)
                    .also { it.timeZone = java.util.TimeZone.getTimeZone("GMT") }
                    .parse(dateStr)?.time ?: 0L
            } catch (e2: Exception) { 0L }
        }
    }
}