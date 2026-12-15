package com.futo.platformplayer.api.media.models.chapters

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Chapters read from a list of time stamps in a video's description, such as
 *
 *     00:00 Intro
 *     03:40 News
 *     01:12:07 Interview
 *
 * for sources that give no chapters of their own.
 */
object DescriptionChapters {
    class Chapter(
        override val name: String,
        override val timeStart: Double,
        override val timeEnd: Double,
        override val type: ChapterType = ChapterType.NORMAL
    ) : IChapter;

    private class Stamp(val time: Double, val title: String, val atLineStart: Boolean);

    /** The end of the last chapter of a video whose duration is not known */
    private const val OPEN_END = 999999.0;

    private const val STAMP = "(?:(\\d{1,3}):)?(\\d{1,2}):(\\d{2})(?!\\d)";
    /** What may stand between a time stamp and its title: brackets, dashes, bullets */
    private const val LEAD = "[\\s\\-–—•*·>#(\\[]*";
    private const val SEPARATOR = "[\\s\\-–—:|.)\\]]*";
    private val _stampFirst = Regex("^$LEAD$STAMP(?:\\s*[-–—]\\s*$STAMP)?$SEPARATOR(.*)$");
    private val _stampLast = Regex("^(.*?)[\\s\\-–—:|(\\[]+$STAMP[)\\]]?\\s*$");
    private val _listNumber = Regex("^\\s*\\d{1,3}[.)]\\s+");
    private val _blocks = setOf("p", "div", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6");

    /**
     * The chapters that [description], plain text or HTML, lists for a video of [durationSeconds]
     * (0 if not known). It takes the longest list of time stamps in rising order, each on its own
     * line with a title. A list has to start at 0:00, or have three stamps that each start their
     * line. That keeps out track lists with a duration per line and times mentioned in the text.
     */
    fun parse(description: String?, durationSeconds: Long = 0): List<IChapter> {
        if(description.isNullOrBlank() || !description.contains(':'))
            return listOf();

        val run = arrayListOf<Stamp>();
        var best: List<Stamp> = listOf();
        fun closeRun() {
            val isList = run.size >= 2 && (run[0].time == 0.0 || (run.size >= 3 && run.all { it.atLineStart }));
            if(isList && run.size > best.size)
                best = run.toList();
            run.clear();
        }
        for(line in toLines(description)) {
            val stamp = parseLine(line) ?: continue;
            if(durationSeconds > 0 && stamp.time >= durationSeconds)
                continue;
            //A second list, or a stray time in the text, starts over
            if(run.isNotEmpty() && stamp.time <= run.last().time)
                closeRun();
            run.add(stamp);
        }
        closeRun();

        val end = if(durationSeconds > 0) durationSeconds.toDouble() else OPEN_END;
        return best.mapIndexed { i, stamp ->
            Chapter(stamp.title, stamp.time, if(i + 1 < best.size) best[i + 1].time else end);
        };
    }

    /**
     * [chapters] with the [skips] (sponsor segments and the like) cut out of them, in the order
     * of the video. A chapter that a skip splits comes back as its part before and its part after.
     * A skip that applies once stays in front of the chapters and cuts nothing.
     */
    fun withSkips(chapters: List<IChapter>, skips: List<IChapter>): List<IChapter> {
        if(skips.isEmpty())
            return chapters;
        val result = ArrayList<IChapter>(skips);
        for(chapter in chapters) {
            var start = chapter.timeStart;
            for(skip in skips.sortedBy { it.timeStart }) {
                if(skip.type == ChapterType.SKIPONCE)
                    continue;
                if(skip.timeEnd <= start || skip.timeStart >= chapter.timeEnd)
                    continue;
                if(skip.timeStart - start >= 1)
                    result.add(Chapter(chapter.name, start, skip.timeStart, chapter.type));
                start = maxOf(start, skip.timeEnd);
            }
            if(chapter.timeEnd - start >= 1)
                result.add(Chapter(chapter.name, start, chapter.timeEnd, chapter.type));
        }
        return result.sortedBy { it.timeStart };
    }

    private fun parseLine(line: String): Stamp? {
        val text = line.trim();
        if(text.length < 5 || text.length > 300)
            return null;

        _stampFirst.find(_listNumber.replaceFirst(text, ""))?.let {
            val time = toSeconds(it.groupValues[1], it.groupValues[2], it.groupValues[3]);
            val title = cleanTitle(it.groupValues[7]);
            if(time != null && title.isNotEmpty())
                return Stamp(time, title, true);
        }
        _stampLast.find(text)?.let {
            val time = toSeconds(it.groupValues[2], it.groupValues[3], it.groupValues[4]);
            val title = cleanTitle(_listNumber.replaceFirst(it.groupValues[1], ""));
            if(time != null && title.isNotEmpty())
                return Stamp(time, title, false);
        }
        return null;
    }
    private fun toSeconds(hours: String, minutes: String, seconds: String): Double? {
        val s = seconds.toIntOrNull() ?: return null;
        val m = minutes.toIntOrNull() ?: return null;
        val h = if(hours.isEmpty()) 0 else (hours.toIntOrNull() ?: return null);
        if(s > 59 || (hours.isNotEmpty() && m > 59))
            return null;
        return (h * 3600 + m * 60 + s).toDouble();
    }
    private fun cleanTitle(title: String): String {
        return title.trim().trim('-', '–', '—', ':', '|', '•', '*', '·').trim();
    }

    private fun toLines(description: String): List<String> {
        if(!description.contains('<') && !description.contains('&'))
            return description.lines();

        val text = StringBuilder();
        fun walk(node: Node) {
            if(node is TextNode)
                text.append(node.wholeText);
            else if(node is Element) {
                val name = node.normalName();
                if(name == "br")
                    text.append('\n');
                val isBlock = _blocks.contains(name);
                if(isBlock)
                    text.append('\n');
                for(child in node.childNodes())
                    walk(child);
                if(isBlock)
                    text.append('\n');
            }
        }
        walk(Jsoup.parseBodyFragment(description.replace("\n", "<br />")).body());
        return text.lines();
    }
}
