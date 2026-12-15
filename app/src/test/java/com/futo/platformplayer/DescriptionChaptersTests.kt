package com.futo.platformplayer

import com.futo.platformplayer.api.media.models.chapters.ChapterType
import com.futo.platformplayer.api.media.models.chapters.DescriptionChapters
import com.futo.platformplayer.api.media.models.chapters.IChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DescriptionChaptersTests {
    private fun List<IChapter>.brief() = map { "${it.timeStart.toInt()}-${it.timeEnd.toInt()} ${it.name}" };

    @Test
    fun readsAListAfterOtherText() {
        val description = """
            Трудовым нерублем! - https://donate.breakfast.show

            Канал Евгения Трикоза - https://www.youtube.com/@trikozzi

            00:00 Закулисье TBS
            03:40 Начало, приветствие
            58:53 «Международная Александра»: ответ Мелони Путину
            01:03:32 «Международная Александра»: реакция и успехи Трампа
            02:10:17 Фото из бота

            #плющев #breakfastshow
        """.trimIndent();
        assertEquals(listOf(
            "0-220 Закулисье TBS",
            "220-3533 Начало, приветствие",
            "3533-3812 «Международная Александра»: ответ Мелони Путину",
            "3812-7817 «Международная Александра»: реакция и успехи Трампа",
            "7817-8000 Фото из бота"
        ), DescriptionChapters.parse(description, 8000).brief());
    }

    @Test
    fun readsHtmlWithLinkedStamps() {
        val description = "Intro text<br><a href=\"https://youtu.be/x?t=0\">0:00</a> - Intro<br />" +
            "<a href=\"https://youtu.be/x?t=95\">1:35</a> - Q&amp;A<br><p>12:00 | Outro</p>";
        assertEquals(listOf("0-95 Intro", "95-720 Q&A", "720-900 Outro"),
            DescriptionChapters.parse(description, 900).brief());
    }

    @Test
    fun readsStampsAtTheEndOfLinesAndInBrackets() {
        assertEquals(listOf("0-61 Intro", "61-600 Main part", "600-999999 Credits"),
            DescriptionChapters.parse("Intro - 0:00\nMain part (1:01)\n3. Credits [10:00]").brief());
        assertEquals(listOf("0-90 First", "90-999999 Second"),
            DescriptionChapters.parse("[0:00] First\n(1:30) Second").brief());
        assertEquals(listOf("0-90 First", "90-999999 Second"),
            DescriptionChapters.parse("1. 0:00 First\n2. 1:30 Second").brief());
        assertEquals(listOf("0-90 First", "90-999999 Second"),
            DescriptionChapters.parse("0:00 - 1:30 First\n1:30 - 4:00 Second").brief());
    }

    @Test
    fun ignoresTextThatIsNoList() {
        assertTrue(DescriptionChapters.parse(null).isEmpty());
        assertTrue(DescriptionChapters.parse("").isEmpty());
        assertTrue(DescriptionChapters.parse("Streams every day at 18:00 on our channel").isEmpty());
        assertTrue(DescriptionChapters.parse("0:00 Only one stamp").isEmpty());
        assertTrue(DescriptionChapters.parse("At 2:15 he says it and at 4:10 he repeats it").isEmpty());
        //A stamp without a title
        assertTrue(DescriptionChapters.parse("0:00\n1:30").isEmpty());
        //No time of day: 99 seconds
        assertTrue(DescriptionChapters.parse("0:99 a\n1:30 b").isEmpty());
    }

    @Test
    fun keepsTheLongestRisingList() {
        val description = "Live at 19:30 tonight\n0:00 Intro\n2:00 Middle\n5:00 End\nMore at 1:00 here";
        assertEquals(listOf("0-120 Intro", "120-300 Middle", "300-999999 End"),
            DescriptionChapters.parse(description).brief());
    }

    @Test
    fun wantsMoreOfAListThatDoesNotStartAtZero() {
        assertEquals(listOf("95-300 a", "300-600 b", "600-999999 c"),
            DescriptionChapters.parse("1:35 a\n5:00 b\n10:00 c").brief());
        assertTrue(DescriptionChapters.parse("1:35 a\n5:00 b").isEmpty());
        //A track list with the length of each track
        assertTrue(DescriptionChapters.parse("Song one 3:12\nSong two 4:05\nSong three 4:40\nSong four 2:58").isEmpty());
    }

    @Test
    fun dropsStampsPastTheEnd() {
        assertEquals(listOf("0-60 a", "60-100 b"),
            DescriptionChapters.parse("0:00 a\n1:00 b\n5:00 c", 100).brief());
    }

    @Test
    fun cutsSkipsOutOfChapters() {
        val chapters = DescriptionChapters.parse("0:00 a\n1:00 b\n2:00 c", 180);
        val skips = listOf(
            DescriptionChapters.Chapter("sponsor", 30.0, 70.0, ChapterType.SKIP),
            DescriptionChapters.Chapter("outro", 170.0, 180.0, ChapterType.SKIPPABLE));
        assertEquals(listOf("0-30 a", "30-70 sponsor", "70-120 b", "120-170 c", "170-180 outro"),
            DescriptionChapters.withSkips(chapters, skips).brief());
        assertEquals(chapters.brief(), DescriptionChapters.withSkips(chapters, listOf()).brief());
    }
}
