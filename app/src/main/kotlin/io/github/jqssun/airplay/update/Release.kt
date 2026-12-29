package io.github.jqssun.airplay.update

// what the download page says, without needing an account or the limited GitHub API
object Release {
    // "…/releases/tag/v1.7.0" -> "1.7.0"; where /releases/latest sends a browser
    fun version(location: String?): String? =
        location?.substringAfterLast("/tag/", "")?.removePrefix("v")?.takeIf { Regex("\\d+(\\.\\d+){1,3}").matches(it) }

    fun newer(found: String, installed: String): Boolean {
        val a = _parts(found); val b = _parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }

    // the line of a shasum file that is about this name
    fun sum(file: String, name: String): String? = file.lineSequence()
        .map { it.trim().split(Regex("\\s+\\*?"), 2) }
        .firstOrNull { it.size == 2 && it[1] == name }?.get(0)?.lowercase()?.takeIf { Regex("[0-9a-f]{64}").matches(it) }

    private fun _parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
}
