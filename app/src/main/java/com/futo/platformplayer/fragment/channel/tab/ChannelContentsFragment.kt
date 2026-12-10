package com.futo.platformplayer.fragment.channel.tab

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.futo.platformplayer.R
import com.futo.platformplayer.Settings
import com.futo.platformplayer.UIDialogs
import com.futo.platformplayer.api.media.models.PlatformAuthorLink
import com.futo.platformplayer.api.media.models.channels.IPlatformChannel
import com.futo.platformplayer.api.media.models.contents.ContentType
import com.futo.platformplayer.api.media.models.contents.IPlatformContent
import com.futo.platformplayer.api.media.platforms.js.models.JSPager
import com.futo.platformplayer.api.media.structures.IAsyncPager
import com.futo.platformplayer.api.media.structures.IPager
import com.futo.platformplayer.api.media.structures.IRefreshPager
import com.futo.platformplayer.api.media.structures.IReplacerPager
import com.futo.platformplayer.api.media.structures.MultiPager
import com.futo.platformplayer.constructs.Event1
import com.futo.platformplayer.constructs.Event2
import com.futo.platformplayer.constructs.Event3
import com.futo.platformplayer.constructs.TaskHandler
import com.futo.platformplayer.dp
import com.futo.platformplayer.engine.exceptions.PluginException
import com.futo.platformplayer.engine.exceptions.ScriptCaptchaRequiredException
import com.futo.platformplayer.exceptions.ChannelException
import com.futo.platformplayer.dialogs.ContentFiltersDialog
import com.futo.platformplayer.fragment.mainactivity.main.FeedView
import com.futo.platformplayer.logging.Logger
import com.futo.platformplayer.models.ContentFilter
import com.futo.platformplayer.models.ContentVisibility
import com.futo.platformplayer.states.StateCache
import com.futo.platformplayer.states.StateHistory
import com.futo.platformplayer.api.media.models.video.IPlatformVideo
import com.futo.platformplayer.states.StatePlatform
import com.futo.platformplayer.states.StatePlugins
import com.futo.platformplayer.states.StateSubscriptions
import com.futo.platformplayer.views.FeedStyle
import com.futo.platformplayer.views.SearchView
import com.futo.platformplayer.views.adapters.ContentPreviewViewHolder
import com.futo.platformplayer.views.adapters.InsertedViewAdapterWithLoader
import com.futo.platformplayer.views.adapters.feedtypes.PreviewContentListAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.max

class ChannelContentsFragment(private val subType: String? = null) : Fragment(), IChannelTabFragment {
    private var _recyclerResults: RecyclerView? = null;
    private var _glmVideo: GridLayoutManager? = null;
    private var _loading = false;
    private var _pager_parent: IPager<IPlatformContent>? = null;
    private var _pager: IPager<IPlatformContent>? = null;
    private var _cache: FeedView.ItemCache<IPlatformContent>? = null;
    private var _channel: IPlatformChannel? = null;
    private var _results: ArrayList<IPlatformContent> = arrayListOf();
    //Everything loaded from the pager; _results is this list with filters applied (unless _showAll).
    private val _allResults: ArrayList<IPlatformContent> = arrayListOf();
    private var _contentFilter: ContentFilter? = null;
    private var _globalFilter: ContentFilter? = null;
    private var _showAll = false;
    private var _autoLoadedPages = 0;
    private var _filterBar: LinearLayout? = null;
    private var _filterBarText: TextView? = null;
    private var _filterBarFiltered: TextView? = null;
    private var _filterBarAll: TextView? = null;
    private var _adapterResults: InsertedViewAdapterWithLoader<ContentPreviewViewHolder>? = null;
    private var _query: String? = null
    private var _searchView: SearchView? = null

    val onContentClicked = Event3<IPlatformContent, Long, Pair<IPager<IPlatformContent>, ArrayList<IPlatformContent>>?>();
    val onContentUrlClicked = Event2<String, ContentType>();
    val onUrlClicked = Event1<String>();
    val onChannelClicked = Event1<PlatformAuthorLink>();
    val onAddToClicked = Event1<IPlatformContent>();
    val onAddToQueueClicked = Event1<IPlatformContent>();
    val onAddToWatchLaterClicked = Event1<IPlatformContent>();
    val onLongPress = Event1<IPlatformContent>();


    private fun getContentPager(channel: IPlatformChannel): IPager<IPlatformContent> {
        Logger.i(TAG, "getContentPager");

        var pager: IPager<IPlatformContent>? = null
        val query = _query
        if (!query.isNullOrBlank()) {
            if(subType != null) {
                Logger.i(TAG, "StatePlatform.instance.searchChannel(channel.url = ${channel.url}, query = ${query}, subType = ${subType})")
                pager = StatePlatform.instance.searchChannel(channel.url, query, subType);
            } else {
                Logger.i(TAG, "StatePlatform.instance.searchChannel(channel.url = ${channel.url}, query = ${query})")
                pager = StatePlatform.instance.searchChannel(channel.url, query);
            }
        } else {
            if(subType != null) {
                pager = StatePlatform.instance.getChannelContent(channel.url, subType);
                Logger.i(TAG, "StatePlatform.instance.getChannelContent(channel.url = ${channel.url}, subType = ${subType})")
            } else {
                pager = StatePlatform.instance.getChannelContent(channel.url);
                Logger.i(TAG, "StatePlatform.instance.getChannelContent(channel.url = ${channel.url})")
            }
        }
        return pager;
    }

    private val _taskLoadVideos = TaskHandler<IPlatformChannel, IPager<IPlatformContent>>({lifecycleScope}, {
            val livePager = getContentPager(it);
            return@TaskHandler if(_channel?.let { StateSubscriptions.instance.isSubscribed(it) } == true)
                StateCache.cachePagerResults(lifecycleScope, livePager);
            else livePager;
        }).success { livePager ->
            setLoading(false);

            setPager(livePager);
        }
        .exception<ScriptCaptchaRequiredException> {  }
        .exception<Throwable> {
            Logger.w(TAG, "Failed to load initial videos.", it);
            UIDialogs.showGeneralRetryErrorDialog(requireContext(), it.message ?: "", it, { loadNextPage() });
    };

    private var _nextPageHandler: TaskHandler<IPager<IPlatformContent>, List<IPlatformContent>> = TaskHandler<IPager<IPlatformContent>, List<IPlatformContent>>({lifecycleScope}, {
        if (it is IAsyncPager<*>)
            it.nextPageAsync();
        else
            it.nextPage();

        processPagerExceptions(it);
        return@TaskHandler it.getResults();
    }).success {
        setLoading(false);
        val posBefore = _results.size;
        //val toAdd = it.filter { it is IPlatformVideo }.map { it as IPlatformVideo }
        _allResults.addAll(it);
        val toAdd = applyFilter(it);
        _results.addAll(toAdd);
        _adapterResults?.let { adapterVideo -> adapterVideo.notifyItemRangeInserted(adapterVideo.childToParentPosition(posBefore), toAdd.size); };
        updateFilterBar();
        if (toAdd.size < it.size) _autoLoadedPages++ else _autoLoadedPages = 0;
        loadMoreIfFilteredTooMuch();
    }.exception<Throwable> {
        Logger.w(TAG, "Failed to load next page.", it);
        UIDialogs.showGeneralRetryErrorDialog(requireContext(), it.message ?: "", it, { loadNextPage() });
    };

    private val _scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            super.onScrolled(recyclerView, dx, dy);

            val recyclerResults = _recyclerResults ?: return;
            val llmVideo = _glmVideo ?: return;

            val visibleItemCount = recyclerResults.childCount;
            val firstVisibleItem = llmVideo.findFirstVisibleItemPosition();
            val visibleThreshold = 15;
            if (!_loading && firstVisibleItem + visibleItemCount + visibleThreshold >= _results.size) {
                loadNextPage();
            }
        }
    };

    override fun setChannel(channel: IPlatformChannel) {
        val c = _channel;
        if (c != null && c.url == channel.url) {
            Logger.i(TAG, "setChannel skipped because previous was same");
            return;
        }

        Logger.i(TAG, "setChannel setChannel=${channel}")

        _taskLoadVideos.cancel();

        _query = null
        _channel = channel;
        _showAll = false;
        _contentFilter = getSubscriptionFilter();
        _globalFilter = StateSubscriptions.instance.globalContentFilters.getContentFilter();
        updateSearchViewVisibility()
        _results.clear();
        _allResults.clear();
        updateFilterBar();
        _adapterResults?.notifyDataSetChanged();

        loadInitial();
    }

    private fun updateSearchViewVisibility() {
        if (subType != null) {
            _searchView?.visibility = View.GONE
            return
        }

        val client = _channel?.id?.pluginId?.let { StatePlatform.instance.getClientOrNull(it) }
        Logger.i(TAG, "_searchView.visible = ${client?.capabilities?.hasSearchChannelContents == true}")
        _searchView?.visibility = if (client?.capabilities?.hasSearchChannelContents == true) View.VISIBLE else View.GONE
    }

    fun setQuery(query: String) {
        _query = query
        _taskLoadVideos.cancel()
        _results.clear()
        _allResults.clear()
        _adapterResults?.notifyDataSetChanged()
        loadInitial()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val view = inflater.inflate(R.layout.fragment_channel_videos, container, false);

        _query = null
        _recyclerResults = view.findViewById(R.id.recycler_videos);

        val searchView = SearchView(requireContext()).apply { layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT) }.apply {
            onEnter.subscribe {
                setQuery(it)
            }
        }
        _searchView = searchView
        updateSearchViewVisibility()
        val filterBar = createFilterBar();
        _filterBar = filterBar;
        updateFilterBar();
        StateSubscriptions.instance.onContentFiltersChanged.subscribe(this) { sub ->
            val channel = _channel ?: return@subscribe;
            if (!sub.isChannel(channel.url)) return@subscribe;
            lifecycleScope.launch(Dispatchers.Main) {
                _contentFilter = sub.getContentFilter();
                rebuildFilteredResults();
            }
        };
        StateSubscriptions.instance.onGlobalContentFiltersChanged.subscribe(this) {
            lifecycleScope.launch(Dispatchers.Main) {
                _globalFilter = StateSubscriptions.instance.globalContentFilters.getContentFilter();
                rebuildFilteredResults();
            }
        };

        _adapterResults = PreviewContentListAdapter(lifecycleScope, view.context, FeedStyle.THUMBNAIL, _results, null, Settings.instance.channel.progressBar, viewsToPrepend = arrayListOf(searchView, filterBar)).apply {
            this.onContentUrlClicked.subscribe(this@ChannelContentsFragment.onContentUrlClicked::emit);
            this.onUrlClicked.subscribe(this@ChannelContentsFragment.onUrlClicked::emit);
            this.onContentClicked.subscribe { content, num ->
                val results = ArrayList(_results)
                this@ChannelContentsFragment.onContentClicked.emit(content, num, Pair(_pager!!, results))
            }
            this.onChannelClicked.subscribe(this@ChannelContentsFragment.onChannelClicked::emit);
            this.onAddToClicked.subscribe(this@ChannelContentsFragment.onAddToClicked::emit);
            this.onAddToQueueClicked.subscribe(this@ChannelContentsFragment.onAddToQueueClicked::emit);
            this.onAddToWatchLaterClicked.subscribe(this@ChannelContentsFragment.onAddToWatchLaterClicked::emit);
            this.onLongPress.subscribe(this@ChannelContentsFragment.onLongPress::emit);
        }

        val numColumns = max((resources.configuration.screenWidthDp.toDouble() / resources.getInteger(R.integer.column_width_dp)).toInt(), 1)
        _glmVideo = GridLayoutManager(view.context, numColumns);
        _recyclerResults?.adapter = _adapterResults;
        _recyclerResults?.layoutManager = _glmVideo;
        _recyclerResults?.addOnScrollListener(_scrollListener);


        return view;
    }

    override fun onDestroyView() {
        super.onDestroyView();
        _recyclerResults?.removeOnScrollListener(_scrollListener);
        _recyclerResults = null;
        _pager = null;
        _query = null
        _searchView = null
        _filterBar = null
        _filterBarText = null
        _filterBarFiltered = null
        _filterBarAll = null
        StateSubscriptions.instance.onContentFiltersChanged.remove(this);
        StateSubscriptions.instance.onGlobalContentFiltersChanged.remove(this);

        _taskLoadVideos.cancel();
        _nextPageHandler.cancel();
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        _glmVideo?.spanCount =
            max((resources.configuration.screenWidthDp.toDouble() / resources.getInteger(R.integer.column_width_dp)).toInt(), 1)
    }

    /*
    private fun setPager(pager: IPager<IPlatformContent>, cache: FeedFragment.ItemCache<IPlatformContent>? = null) {
        if (_pager_parent != null && _pager_parent is IRefreshPager<*>) {
            (_pager_parent as IRefreshPager<*>).onPagerError?.remove(this);
            (_pager_parent as IRefreshPager<*>).onPagerChanged?.remove(this);
            _pager_parent = null;
        }

        if(pager is IRefreshPager<*>) {
            _pager_parent = pager;
            _pager = pager.getCurrentPager() as IPager<IPlatformContent>;
            pager.onPagerChanged.subscribe {
                lifecycleScope.launch(Dispatchers.Main) {
                    setPager(it as IPager<IPlatformContent>);
                }
            };
            pager.onPagerError.subscribe {
                Logger.e(TAG, "Search pager failed: ${it.message}", it);
                if(it is PluginException)
                    UIDialogs.toast("Plugin [${it.config.name}] failed due to:\n${it.message}");
                else
                    UIDialogs.toast("Plugin failed due to:\n${it.message}");
            };
        }
        else _pager = pager;
        _cache = cache;

        processPagerExceptions(pager);

        _results.clear();
        val toAdd = pager.getResults();
        _results.addAll(toAdd);
        _adapterResults?.notifyDataSetChanged();
        _recyclerResults?.scrollToPosition(0);
    }*/

    fun setPager(pager: IPager<IPlatformContent>, cache: FeedView.ItemCache<IPlatformContent>? = null) {
        if (_pager_parent != null && _pager_parent is IRefreshPager<*>) {
            (_pager_parent as IRefreshPager<*>).onPagerError.remove(this);
            (_pager_parent as IRefreshPager<*>).onPagerChanged.remove(this);
            _pager_parent = null;
        }
        if(_pager is IReplacerPager<*>)
            (_pager as IReplacerPager<*>).onReplaced.remove(this);

        var pagerToSet: IPager<IPlatformContent>?;
        if(pager is IRefreshPager<*>) {
            _pager_parent = pager;
            pagerToSet = pager.getCurrentPager() as IPager<IPlatformContent>;
            pager.onPagerChanged.subscribe(this) {

                lifecycleScope.launch(Dispatchers.Main) {
                    try {
                        loadPagerInternal(it as IPager<IPlatformContent>);
                    } catch (e: Throwable) {
                        Logger.e(TAG, "loadPagerInternal failed.", e)
                    }
                }
            };
            pager.onPagerError.subscribe(this) {
                Logger.e(TAG, "Search pager failed: ${it.message}", it);
                if(it is PluginException)
                    UIDialogs.toast("Plugin [${it.config.name}] failed due to:\n${it.message}");
                else
                    UIDialogs.toast("Plugin failed due to:\n${it.message}");
            };
        }
        else pagerToSet = pager;

        loadPagerInternal(pagerToSet, cache);
    }
    private fun loadPagerInternal(pager: IPager<IPlatformContent>, cache: FeedView.ItemCache<IPlatformContent>? = null) {
        _cache = cache;

        if(_pager is IReplacerPager<*>)
            (_pager as IReplacerPager<*>).onReplaced.remove(this);
        if(pager is IReplacerPager<*>) {
            pager.onReplaced.subscribe(this) { oldItem, newItem ->
                if(_pager != pager)
                    return@subscribe;

                if(_pager !is IPager<IPlatformContent>)
                    return@subscribe;


                lifecycleScope.launch(Dispatchers.Main) {
                    val allIndex = _allResults.indexOfFirst { it == oldItem };
                    if (allIndex >= 0)
                        _allResults[allIndex] = newItem as IPlatformContent;
                    val toReplaceIndex = _results.indexOfFirst { it == oldItem };
                    if (toReplaceIndex >= 0) {
                        _results[toReplaceIndex] = newItem as IPlatformContent;
                        _adapterResults?.let {
                            it.notifyItemChanged(it.childToParentPosition(toReplaceIndex));
                        }
                    }
                }
            }
        }

        _pager = pager;

        processPagerExceptions(pager);

        _results.clear();
        _allResults.clear();
        val toAdd = pager.getResults();
        _allResults.addAll(toAdd);
        _results.addAll(applyFilter(toAdd));
        //insertPagerResults(toAdd, true);
        _adapterResults?.notifyDataSetChanged();
        _recyclerResults?.scrollToPosition(0);
        _autoLoadedPages = 0;
        updateFilterBar();
        loadMoreIfFilteredTooMuch();
    }

    private fun getSubscriptionFilter(): ContentFilter? {
        val channel = _channel ?: return null;
        return StateSubscriptions.instance.getSubscription(channel.url)?.getContentFilter();
    }

    private fun isFilterActive(): Boolean = _contentFilter != null || _globalFilter != null || Settings.instance.subscriptions.hideWatched;

    private fun applyFilter(items: List<IPlatformContent>): List<IPlatformContent> {
        if (_showAll || !isFilterActive()) return items;
        val visibility = ContentVisibility(_contentFilter, _globalFilter) {
            StateHistory.instance.isHiddenAsWatched(it)
        };
        return items.filter { visibility.hiddenReason(it) == null };
    }

    private fun rebuildFilteredResults(loadMore: Boolean = true) {
        _results.clear();
        _results.addAll(applyFilter(_allResults));
        _adapterResults?.notifyDataSetChanged();
        updateFilterBar();
        if (loadMore) {
            _autoLoadedPages = 0;
            loadMoreIfFilteredTooMuch();
        }
    }

    //When filters hide most of a page the list can end up too short to scroll, so fetch more pages (bounded).
    private fun loadMoreIfFilteredTooMuch() {
        if (_showAll || !isFilterActive() || _loading) return;
        if (_results.size >= 12 || _autoLoadedPages >= 5) return;
        if (_results.size == _allResults.size) return;
        loadNextPage();
    }

    private fun setShowAll(showAll: Boolean) {
        if (_showAll == showAll) return;
        _showAll = showAll;
        rebuildFilteredResults();
        _recyclerResults?.scrollToPosition(0);
    }

    private fun createFilterBar(): LinearLayout {
        val ctx = requireContext();
        val res = ctx.resources;
        fun pill(textRes: Int, onClick: () -> Unit) = TextView(ctx).apply {
            text = ctx.getString(textRes);
            textSize = 12f;
            setTextColor(ContextCompat.getColor(ctx, R.color.white));
            setPadding(12.dp(res), 5.dp(res), 12.dp(res), 5.dp(res));
            setOnClickListener { onClick() };
        };
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL;
            gravity = Gravity.CENTER_VERTICAL;
            setPadding(12.dp(res), 6.dp(res), 8.dp(res), 6.dp(res));
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        };
        val label = TextView(ctx).apply {
            textSize = 12f;
            setTextColor(ContextCompat.getColor(ctx, R.color.gray_ac));
            maxLines = 2;
        };
        val filtered = pill(R.string.channel_filter_filtered) { setShowAll(false) };
        val all = pill(R.string.channel_filter_all) { setShowAll(true) };
        val edit = TextView(ctx).apply {
            text = ctx.getString(R.string.edit);
            textSize = 12f;
            setTextColor(ContextCompat.getColor(ctx, R.color.colorPrimary));
            setPadding(12.dp(res), 5.dp(res), 4.dp(res), 5.dp(res));
            setOnClickListener {
                val channel = _channel ?: return@setOnClickListener;
                //On unsubscribed channels, Edit opens the global rules.
                val sub = StateSubscriptions.instance.getSubscription(channel.url);
                _contentFilter = sub?.getContentFilter();
                _globalFilter = StateSubscriptions.instance.globalContentFilters.getContentFilter();
                rebuildFilteredResults(loadMore = false);
                ContentFiltersDialog(ctx, sub, channelSamples = _allResults.toList()).show();
            };
        };
        bar.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(filtered, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = 4.dp(res) });
        bar.addView(all);
        bar.addView(edit);
        _filterBarText = label;
        _filterBarFiltered = filtered;
        _filterBarAll = all;
        return bar;
    }

    private fun updateFilterBar() {
        val bar = _filterBar ?: return;
        if (!isFilterActive()) {
            bar.visibility = View.GONE;
            return;
        }
        bar.visibility = View.VISIBLE;
        val ctx = bar.context;
        _filterBarFiltered?.setBackgroundResource(if (!_showAll) R.drawable.background_pill_toggled else R.drawable.background_pill_untoggled);
        _filterBarAll?.setBackgroundResource(if (_showAll) R.drawable.background_pill_toggled else R.drawable.background_pill_untoggled);
        _filterBarText?.text = if (_showAll) ctx.getString(R.string.channel_filter_showing_all)
            else ctx.getString(R.string.channel_filter_hidden_count).replace("{count}", (_allResults.size - _results.size).toString());
    }

    private fun loadInitial() {
        Logger.i(TAG, "loadInitial")
        val channel: IPlatformChannel = _channel ?: return;
        setLoading(true);
        _taskLoadVideos.run(channel);
    }

    private fun loadNextPage() {
        val pager: IPager<IPlatformContent> = _pager ?: return;
        if(_pager?.hasMorePages() ?: false) {
            setLoading(true);
            _nextPageHandler.run(pager);
        }
    }

    private fun setLoading(loading: Boolean) {
        _loading = loading;
        _adapterResults?.setLoading(loading);
    }

    private fun processPagerExceptions(pager: IPager<*>) {
        if(pager is MultiPager<*> && pager.allowFailure) {
            val ex = pager.getResultExceptions();
            for(kv in ex) {
                val jsVideoPager: JSPager<*>? = if(kv.key is MultiPager<*>)
                    (kv.key as MultiPager<*>).findPager { it is JSPager<*> } as JSPager<*>?;
                else if(kv.key is JSPager<*>)
                    kv.key as JSPager<*>;
                else null;

                context?.let {
                    lifecycleScope.launch(Dispatchers.Main) {
                        try {
                            val channel = if(kv.value is ChannelException) (kv.value as ChannelException).channelNameOrUrl else null;
                            if(jsVideoPager != null)
                                UIDialogs.toast(it, "Plugin ${jsVideoPager.getPluginConfig().name} failed:\n" +
                                        (if(!channel.isNullOrEmpty()) "(${channel}) " else "") +
                                        "${kv.value.message}", false);
                            else
                                UIDialogs.toast(it, kv.value.message ?: "", false);
                        } catch (e: Throwable) {
                            Logger.e(TAG, "Failed to show toast.", e)
                        }
                    }
                }
            }
        }
    }

    companion object {
        val TAG = "VideoListFragment";
        fun newInstance(subType: String? = null) = ChannelContentsFragment(subType).apply { }
    }
}
