package com.example.ingameclipboardbubble

/**
 * Parses only a balanced nickname group at the very end of a line.
 * The original input is never modified; callers retain it separately.
 */
data class ParsedGameName(val name: String, val nickname: String)

object NicknameParser {
    private val trailingNickname = Regex("^(.*\\S)\\s*\\(([^()]*)\\)$")

    fun parse(line: String): ParsedGameName? {
        val match = trailingNickname.matchEntire(line) ?: return null
        val nickname = match.groupValues[2].trim()
        if (nickname.isEmpty()) return null
        return ParsedGameName(match.groupValues[1], nickname)
    }
}
