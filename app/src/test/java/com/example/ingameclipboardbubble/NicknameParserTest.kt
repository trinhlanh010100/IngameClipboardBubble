package com.example.ingameclipboardbubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NicknameParserTest {
    @Test
    fun recognizesUserExamplesWithoutSpaceBeforeParentheses() {
        assertEquals(ParsedGameName("ʙᴅ‿⁎UI.Raye", "j6"), NicknameParser.parse("ʙᴅ‿⁎UI.Raye(j6)"))
        assertEquals(ParsedGameName("-ULTRAINSTINCT-", "e4"), NicknameParser.parse("-ULTRAINSTINCT-(e4)"))
        assertEquals(ParsedGameName("꧁༒Đat.", "D5"), NicknameParser.parse("꧁༒Đat.  (D5)"))
    }

    @Test
    fun recognizesNicknameWithOrWithoutSeparatorWhitespace() {
        assertEquals(ParsedGameName("Player", "tag"), NicknameParser.parse("Player (tag)"))
        assertEquals(ParsedGameName("Player", "tag"), NicknameParser.parse("Player(tag)"))
    }

    @Test
    fun doesNotParseParenthesesInTheMiddleOrUnbalancedParentheses() {
        assertNull(NicknameParser.parse("Player(tag)extra"))
        assertNull(NicknameParser.parse("Player(tag"))
        assertNull(NicknameParser.parse("Player)tag("))
    }

    @Test
    fun doesNotExtractBlankNickname() {
        assertNull(NicknameParser.parse("Player(   )"))
    }

    @Test
    fun retainsUnicodeAndPunctuationInTheParsedName() {
        assertEquals(ParsedGameName("ŠﾐE•Heo", "D5"), NicknameParser.parse("ŠﾐE•Heo(D5)"))
    }
}
