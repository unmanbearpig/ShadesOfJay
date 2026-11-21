package com.futo.platformplayer.states

import com.futo.platformplayer.stores.FragmentedStorage
import com.futo.platformplayer.stores.StringHashSetStorage
import com.futo.platformplayer.stores.StringStorage
import com.futo.platformplayer.stores.StringStringMapStorage
import com.futo.platformplayer.api.media.models.PlatformAuthorLink
import com.futo.platformplayer.api.media.models.contents.IPlatformContent

class StateMeta {
    val hiddenVideos = FragmentedStorage.get<StringHashSetStorage>("hiddenVideos");
    val hiddenCreators = FragmentedStorage.get<StringHashSetStorage>("hiddenCreators");
    //Display names for hidden (blocked) creators, keyed by creator url. Older entries may lack a name.
    private val hiddenCreatorNames = FragmentedStorage.get<StringStringMapStorage>("hiddenCreatorNames");

    val lastCommentSection = FragmentedStorage.get<StringStorage>("defaultCommentSection");

    fun getLastCommentSection(): Int{
        return when(lastCommentSection.value){
            "Polycentric" -> 0;
            "Platform" -> 1;
            else -> 0
        }
    }
    fun setLastCommentSection(value: Int) {
        when(value) {
            0 -> lastCommentSection.setAndSave("Polycentric");
            1 -> lastCommentSection.setAndSave("Platform");
            else -> lastCommentSection.setAndSave("");
        }
    }

    fun isVideoHidden(videoUrl: String) : Boolean {
        return hiddenVideos.contains(videoUrl);
    }
    fun addHiddenVideo(videoUrl: String) {
        hiddenVideos.addDistinct(videoUrl);
        hiddenVideos.save();
    }
    fun removeHiddenVideo(videoUrl: String) {
        hiddenVideos.remove(videoUrl);
        hiddenVideos.save();
    }
    fun removeAllHiddenVideos() {
        hiddenVideos.removeAll();
        hiddenVideos.save();
    }


    fun isCreatorHidden(creatorUrl: String): Boolean {
        return hiddenCreators.contains(creatorUrl);
    }
    fun isCreatorHidden(author: PlatformAuthorLink): Boolean {
        return isCreatorHidden(author.url);
    }
    /** True when the content's creator is blocked. Hidden blocked creators are filtered from every feed. */
    fun isContentFromHiddenCreator(content: IPlatformContent): Boolean {
        return isCreatorHidden(content.author.url);
    }
    fun <T : IPlatformContent> filterHiddenCreators(contents: List<T>): List<T> {
        if(hiddenCreators.getAllValues().isEmpty())
            return contents;
        return contents.filter { !isContentFromHiddenCreator(it) };
    }

    fun addHiddenCreator(creatorUrl: String, name: String? = null) {
        if(creatorUrl.isEmpty())
            return;
        hiddenCreators.addDistinct(creatorUrl);
        hiddenCreators.save();
        if(!name.isNullOrEmpty()) {
            synchronized(hiddenCreatorNames) {
                hiddenCreatorNames.map[creatorUrl] = name;
            }
            hiddenCreatorNames.save();
        }
    }
    fun addHiddenCreator(author: PlatformAuthorLink) {
        addHiddenCreator(author.url, author.name);
    }
    fun removeHiddenCreator(creatorUrl: String) {
        hiddenCreators.remove(creatorUrl);
        hiddenCreators.save();
        synchronized(hiddenCreatorNames) {
            hiddenCreatorNames.map.remove(creatorUrl);
        }
        hiddenCreatorNames.save();
    }
    fun removeAllHiddenCreators() {
        hiddenCreators.removeAll();
        hiddenCreators.save();
        synchronized(hiddenCreatorNames) {
            hiddenCreatorNames.map.clear();
        }
        hiddenCreatorNames.save();
    }

    /** All hidden creators as (url, display name), sorted by name. Name falls back to the url. */
    fun getHiddenCreators(): List<Pair<String, String>> {
        val urls = hiddenCreators.getAllValues();
        val names = synchronized(hiddenCreatorNames) { HashMap(hiddenCreatorNames.map) };
        return urls.map { Pair(it, names[it] ?: it) }.sortedBy { it.second.lowercase() };
    }

    companion object {
        private var _instance : StateMeta? = null;
        val instance : StateMeta
            get(){
            if(_instance == null)
                _instance = StateMeta();
            return _instance!!;
        };

        fun finish() {
            _instance?.let {
                _instance = null;
            }
        }
    }
}