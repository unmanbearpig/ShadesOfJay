package com.futo.platformplayer.dialogs

import android.app.AlertDialog
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.futo.platformplayer.R
import com.futo.platformplayer.UIDialogs
import com.futo.platformplayer.api.media.models.contents.IPlatformContent
import com.futo.platformplayer.api.media.structures.IAsyncPager
import com.futo.platformplayer.api.media.structures.IPager
import com.futo.platformplayer.dp
import com.futo.platformplayer.logging.Logger
import com.futo.platformplayer.models.ContentFilter
import com.futo.platformplayer.models.ContentFilterRule
import com.futo.platformplayer.models.ContentVisibility
import com.futo.platformplayer.models.ContentVisibility.HiddenReason
import com.futo.platformplayer.models.Subscription
import com.futo.platformplayer.states.StateCache
import com.futo.platformplayer.states.StateHistory
import com.futo.platformplayer.states.StatePlatform
import com.futo.platformplayer.states.StateSubscriptions
import com.futo.platformplayer.toHumanNowDiffString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Edits a subscription's regex title filters and length limits, or the global ones when [subscription] is null.
 * From a channel page, both previews use the loaded videos and all active filters. Elsewhere they preview the
 * rules being edited using cached and recent channel videos or, for global rules, the cached subscriptions feed.
 */
class ContentFiltersDialog(
    context: Context,
    private val subscription: Subscription?,
    private val channelSamples: List<IPlatformContent>? = null,
    private val onSaved: (() -> Unit)? = null
) : AlertDialog(context) {
    private val _scope = CoroutineScope(SupervisorJob() + Dispatchers.Main);
    private val _handler = Handler(Looper.getMainLooper());
    private val _refreshRunnable = Runnable { refreshPreview() };

    private val _global = StateSubscriptions.instance.globalContentFilters;
    private val _rules: MutableList<ContentFilterRule> = (subscription?.contentFilters ?: _global.rules).toMutableList();
    private var _samples: List<IPlatformContent> = channelSamples.orEmpty();
    //Parsed length limits in seconds (0 = none), null while the field holds an invalid value.
    private var _minDuration: Long? = subscription?.minDurationSeconds ?: _global.minDurationSeconds;
    private var _maxDuration: Long? = subscription?.maxDurationSeconds ?: _global.maxDurationSeconds;

    //Editor state; _editingIndex is null in list mode and -1 for a new rule.
    private var _editingIndex: Int? = null;
    private var _draftMode = ContentFilterRule.Mode.BLACKLIST;
    private var _onlyMatches = false;
    private var _onlyHidden = false;

    private lateinit var _textTitle: TextView;
    private lateinit var _paneList: LinearLayout;
    private lateinit var _paneEdit: LinearLayout;
    private lateinit var _scrollRules: ScrollView;
    private lateinit var _containerRules: LinearLayout;
    private lateinit var _textNoRules: TextView;
    private lateinit var _editMinDuration: EditText;
    private lateinit var _editMaxDuration: EditText;
    private lateinit var _textLengthCount: TextView;
    private lateinit var _textLengthInfo: TextView;
    private lateinit var _buttonModeBlacklist: TextView;
    private lateinit var _buttonModeWhitelist: TextView;
    private lateinit var _textModeDescription: TextView;
    private lateinit var _editPattern: EditText;
    private lateinit var _checkCaseSensitive: CheckBox;
    private lateinit var _textError: TextView;
    private lateinit var _textPreviewSummary: TextView;
    private lateinit var _checkPreviewOnly: CheckBox;
    private lateinit var _textPreviewStatus: TextView;
    private lateinit var _buttonDelete: View;
    private lateinit var _buttonCancel: TextView;
    private lateinit var _textConfirm: TextView;
    private val _adapter = PreviewAdapter();

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState);
        setContentView(LayoutInflater.from(context).inflate(R.layout.dialog_content_filters, null));

        _textTitle = findViewById(R.id.text_title);
        _paneList = findViewById(R.id.pane_list);
        _paneEdit = findViewById(R.id.pane_edit);
        _scrollRules = findViewById(R.id.scroll_rules);
        _containerRules = findViewById(R.id.container_rules);
        _textNoRules = findViewById(R.id.text_no_rules);
        _editMinDuration = findViewById(R.id.edit_min_duration);
        _editMaxDuration = findViewById(R.id.edit_max_duration);
        _textLengthCount = findViewById(R.id.text_length_count);
        _textLengthInfo = findViewById(R.id.text_length_info);
        _buttonModeBlacklist = findViewById(R.id.button_mode_blacklist);
        _buttonModeWhitelist = findViewById(R.id.button_mode_whitelist);
        _textModeDescription = findViewById(R.id.text_mode_description);
        _editPattern = findViewById(R.id.edit_pattern);
        _checkCaseSensitive = findViewById(R.id.check_case_sensitive);
        _textError = findViewById(R.id.text_error);
        _textPreviewSummary = findViewById(R.id.text_preview_summary);
        _checkPreviewOnly = findViewById(R.id.check_preview_only);
        _textPreviewStatus = findViewById(R.id.text_preview_status);
        _buttonDelete = findViewById(R.id.button_delete);
        _buttonCancel = findViewById(R.id.button_cancel);
        _textConfirm = findViewById(R.id.text_confirm);

        findViewById<TextView>(R.id.text_channel).text = subscription?.channel?.name ?: context.getString(R.string.global_filters_scope);

        val recycler = findViewById<RecyclerView>(R.id.recycler_preview);
        recycler.layoutManager = LinearLayoutManager(context);
        recycler.adapter = _adapter;

        findViewById<View>(R.id.button_add).setOnClickListener { startEditing(-1) };
        _buttonModeBlacklist.setOnClickListener { setDraftMode(ContentFilterRule.Mode.BLACKLIST) };
        _buttonModeWhitelist.setOnClickListener { setDraftMode(ContentFilterRule.Mode.WHITELIST) };
        _checkCaseSensitive.setOnCheckedChangeListener { _, _ -> schedulePreview(0) };
        _editPattern.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { schedulePreview(150) }
        });
        _editMinDuration.setText(ContentFilter.formatDuration(_minDuration ?: 0));
        _editMaxDuration.setText(ContentFilter.formatDuration(_maxDuration ?: 0));
        val lengthWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { parseLengths(); schedulePreview(150) }
        };
        _editMinDuration.addTextChangedListener(lengthWatcher);
        _editMaxDuration.addTextChangedListener(lengthWatcher);
        _checkPreviewOnly.setOnCheckedChangeListener { _, checked ->
            if (_editingIndex != null) _onlyMatches = checked else _onlyHidden = checked;
            schedulePreview(0);
        };

        _buttonDelete.setOnClickListener {
            val index = _editingIndex ?: return@setOnClickListener;
            if (index >= 0 && index < _rules.size)
                _rules.removeAt(index);
            stopEditing();
        };
        _buttonCancel.setOnClickListener {
            if (_editingIndex != null) stopEditing() else dismiss();
        };
        findViewById<View>(R.id.button_confirm).setOnClickListener {
            if (_editingIndex != null) applyDraft() else save();
        };

        setOnDismissListener {
            _handler.removeCallbacks(_refreshRunnable);
            _scope.cancel();
        };

        stopEditing();
        loadSamples();
    }

    override fun onStart() {
        super.onStart();
        window?.let {
            it.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            it.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (context.resources.displayMetrics.heightPixels * 0.9).toInt());
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (_editingIndex != null) stopEditing() else super.onBackPressed();
    }

    private fun startEditing(index: Int) {
        val rule = if (index >= 0) _rules.getOrNull(index) else null;
        _editingIndex = index;
        _draftMode = rule?.mode ?: ContentFilterRule.Mode.BLACKLIST;
        _editPattern.setText(rule?.pattern ?: "");
        _editPattern.setSelection(_editPattern.text.length);
        _checkCaseSensitive.isChecked = rule?.caseSensitive ?: false;
        _textError.visibility = View.GONE;

        _textTitle.text = context.getString(if (rule == null) R.string.add_title_filter_title else R.string.edit_title_filter_title);
        _paneList.visibility = View.GONE;
        _paneEdit.visibility = View.VISIBLE;
        _buttonDelete.visibility = if (rule != null) View.VISIBLE else View.GONE;
        _buttonCancel.text = context.getString(R.string.back);
        _textConfirm.text = context.getString(R.string.apply);
        _checkPreviewOnly.text = context.getString(R.string.only_matches);
        _checkPreviewOnly.isChecked = _onlyMatches;
        updateModeButtons();

        _editPattern.requestFocus();
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        schedulePreview(0);
    }

    private fun stopEditing() {
        _editingIndex = null;
        _textTitle.text = context.getString(if (subscription != null) R.string.title_filters else R.string.global_filters);
        _paneList.visibility = View.VISIBLE;
        _paneEdit.visibility = View.GONE;
        _buttonDelete.visibility = View.GONE;
        _buttonCancel.text = context.getString(R.string.cancel);
        _textConfirm.text = context.getString(R.string.save);
        _checkPreviewOnly.text = context.getString(R.string.only_hidden);
        _checkPreviewOnly.isChecked = _onlyHidden;
        _editPattern.clearFocus();
        _editMinDuration.clearFocus();
        _editMaxDuration.clearFocus();
        currentFocus?.let { view ->
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0);
        }
        schedulePreview(0);
    }

    private fun setDraftMode(mode: ContentFilterRule.Mode) {
        _draftMode = mode;
        updateModeButtons();
        schedulePreview(0);
    }

    private fun updateModeButtons() {
        val blacklist = _draftMode == ContentFilterRule.Mode.BLACKLIST;
        _buttonModeBlacklist.setBackgroundResource(if (blacklist) R.drawable.background_pill_toggled else R.drawable.background_pill_untoggled);
        _buttonModeWhitelist.setBackgroundResource(if (!blacklist) R.drawable.background_pill_toggled else R.drawable.background_pill_untoggled);
        _textModeDescription.text = context.getString(if (blacklist) R.string.filter_mode_blacklist_description else R.string.filter_mode_whitelist_description);
    }

    private fun draftRule(): ContentFilterRule =
        ContentFilterRule(_editPattern.text.toString(), _draftMode, _checkCaseSensitive.isChecked);

    /** The rule set as it would be with the draft applied (an invalid draft is simply ignored by ContentFilter). */
    private fun rulesWithDraft(draft: ContentFilterRule): List<ContentFilterRule> {
        val index = _editingIndex ?: return _rules;
        val result = _rules.toMutableList();
        if (index >= 0 && index < result.size) result[index] = draft else result.add(draft);
        return result;
    }

    private fun applyDraft() {
        val draft = draftRule();
        val compiled = ContentFilterRule.compile(draft.pattern, draft.caseSensitive);
        if (compiled.isFailure) {
            _textError.text = if (draft.pattern.isEmpty()) context.getString(R.string.pattern_empty)
                else context.getString(R.string.invalid_regex).replace("{error}", compiled.exceptionOrNull()?.message ?: "");
            _textError.visibility = View.VISIBLE;
            return;
        }
        val index = _editingIndex ?: return;
        if (index >= 0 && index < _rules.size) _rules[index] = draft else _rules.add(draft);
        stopEditing();
    }

    /** Parses the length fields into [_minDuration]/[_maxDuration] and shows any problem. Returns true when both are valid. */
    private fun parseLengths(): Boolean {
        _minDuration = ContentFilter.parseDuration(_editMinDuration.text.toString()).getOrNull();
        _maxDuration = ContentFilter.parseDuration(_editMaxDuration.text.toString()).getOrNull();
        val min = _minDuration;
        val max = _maxDuration;
        val error = when {
            min == null || max == null -> context.getString(R.string.filter_length_invalid);
            min > 0 && max > 0 && min > max -> context.getString(R.string.filter_length_min_over_max);
            else -> null;
        };
        _textLengthInfo.text = error ?: context.getString(R.string.filter_length_description);
        _textLengthInfo.setTextColor(ContextCompat.getColor(context, if (error != null) R.color.pastel_red else R.color.gray_8c));
        return error == null;
    }

    private fun previewVisibility(rules: List<ContentFilterRule>): ContentVisibility {
        val editedFilter = ContentFilter.of(rules, _minDuration ?: 0, _maxDuration ?: 0);
        val channelFilter = if (subscription != null) editedFilter else null;
        val globalFilter = when {
            subscription == null -> editedFilter
            channelSamples != null -> _global.getContentFilter()
            else -> null
        };
        return ContentVisibility(channelFilter, globalFilter) {
            channelSamples != null && StateHistory.instance.isHiddenAsWatched(it)
        };
    }

    private fun save() {
        if (!parseLengths()) {
            UIDialogs.toast(context, _textLengthInfo.text.toString());
            return;
        }
        if (subscription != null) {
            subscription.minDurationSeconds = _minDuration ?: 0;
            subscription.maxDurationSeconds = _maxDuration ?: 0;
            subscription.contentFilters = _rules.toList();
            subscription.save();
            StateSubscriptions.instance.onContentFiltersChanged.emit(subscription);
        } else {
            _global.minDurationSeconds = _minDuration ?: 0;
            _global.maxDurationSeconds = _maxDuration ?: 0;
            _global.rules = _rules.toList();
            StateSubscriptions.instance.saveGlobalContentFilters();
        }
        UIDialogs.toast(context, context.getString(R.string.title_filters_saved));
        onSaved?.invoke();
        dismiss();
    }

    private fun schedulePreview(delayMs: Long) {
        _handler.removeCallbacks(_refreshRunnable);
        _handler.postDelayed(_refreshRunnable, delayMs);
    }

    private fun refreshPreview() {
        if (_editingIndex != null) refreshEditPreview() else refreshListPreview();
    }

    private fun refreshListPreview() {
        _containerRules.removeAllViews();
        val samples = _samples;
        for ((index, rule) in _rules.withIndex()) {
            val regex = rule.toRegexOrNull();
            val matched = if (regex == null) 0 else samples.count { regex.containsMatchIn(it.name) };
            val countText = if (rule.mode == ContentFilterRule.Mode.BLACKLIST)
                context.getString(R.string.filter_rule_hides).replace("{count}", matched.toString())
            else context.getString(R.string.filter_rule_keeps).replace("{count}", matched.toString());
            _containerRules.addView(createRuleRow(index, rule, if (samples.isEmpty()) "" else countText));
        }
        _textNoRules.visibility = if (_rules.isEmpty()) View.VISIBLE else View.GONE;
        _scrollRules.layoutParams = _scrollRules.layoutParams.apply {
            height = if (_rules.size > 4) (4 * 44).dp(context.resources) else ViewGroup.LayoutParams.WRAP_CONTENT;
        };

        val lengthFilter = ContentFilter.of(listOf(), _minDuration ?: 0, _maxDuration ?: 0);
        _textLengthCount.text = if (lengthFilter == null || samples.isEmpty()) ""
            else context.getString(R.string.filter_rule_hides).replace("{count}", samples.count { !lengthFilter.isAllowed(it) }.toString());

        val visibility = previewVisibility(_rules);
        val rows = ArrayList<PreviewRow>();
        var hiddenCount = 0;
        for (item in samples) {
            val hiddenReason = visibility.hiddenReason(item);
            val hidden = hiddenReason != null;
            if (hidden) hiddenCount++;
            if (_onlyHidden && !hidden) continue;
            rows.add(PreviewRow(item.name, subtextFor(item, hiddenReason), hidden, hidden));
        }
        _textPreviewSummary.text = context.getString(R.string.filter_preview_effect)
            .replace("{shown}", (samples.size - hiddenCount).toString())
            .replace("{total}", samples.size.toString())
            .replace("{hidden}", hiddenCount.toString());
        _adapter.setRows(rows);
    }

    private fun refreshEditPreview() {
        val draft = draftRule();
        val compiled = ContentFilterRule.compile(draft.pattern, draft.caseSensitive);
        val regex = compiled.getOrNull();
        if (compiled.isFailure && draft.pattern.isNotEmpty()) {
            _textError.text = context.getString(R.string.invalid_regex).replace("{error}", compiled.exceptionOrNull()?.message?.lineSequence()?.firstOrNull() ?: "");
            _textError.visibility = View.VISIBLE;
        } else {
            _textError.visibility = View.GONE;
        }

        val visibility = previewVisibility(rulesWithDraft(draft));
        val highlightColor = ContextCompat.getColor(context, R.color.colorPrimary);
        val samples = _samples;
        val rows = ArrayList<PreviewRow>();
        var matchedCount = 0;
        var hiddenCount = 0;
        for (item in samples) {
            val title = item.name;
            val matches = regex?.findAll(title)?.filter { it.range.last >= it.range.first }?.toList() ?: listOf();
            val isMatch = regex != null && (matches.isNotEmpty() || regex.containsMatchIn(title));
            val hiddenReason = visibility.hiddenReason(item);
            val hidden = hiddenReason != null;
            if (isMatch) matchedCount++;
            if (hidden) hiddenCount++;
            if (_onlyMatches && !isMatch) continue;

            val text: CharSequence = if (matches.isEmpty()) title else SpannableString(title).apply {
                for (m in matches) {
                    val start = m.range.first;
                    val end = m.range.last + 1;
                    setSpan(ForegroundColorSpan(0xFFFFFFFF.toInt()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    setSpan(BackgroundColorSpan(highlightColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            };
            rows.add(PreviewRow(text, subtextFor(item, hiddenReason), hidden, !isMatch));
        }
        _textPreviewSummary.text = context.getString(R.string.filter_preview_matches)
            .replace("{matched}", matchedCount.toString())
            .replace("{total}", samples.size.toString())
            .replace("{hidden}", hiddenCount.toString());
        _adapter.setRows(rows);
    }

    private fun subtextFor(item: IPlatformContent, hiddenReason: HiddenReason?): String {
        val parts = ArrayList<String>();
        if (subscription == null) parts.add(item.author.name);
        ContentFilter.durationOf(item)?.let { parts.add(ContentFilter.formatDuration(it)) };
        item.datetime?.let { parts.add("${it.toHumanNowDiffString()} ago") };
        val status = when (hiddenReason) {
            HiddenReason.CHANNEL_FILTER -> R.string.filter_hidden_by_channel
            HiddenReason.GLOBAL_FILTER -> R.string.filter_hidden_by_global
            HiddenReason.WATCHED -> R.string.filter_hidden_as_watched
            null -> R.string.filter_shown
        };
        parts.add(context.getString(status));
        return parts.joinToString(" · ");
    }

    private fun createRuleRow(index: Int, rule: ContentFilterRule, countText: String): View {
        val res = context.resources;
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL;
            gravity = Gravity.CENTER_VERTICAL;
            minimumHeight = 44.dp(res);
            isClickable = true;
            setBackgroundResource(android.R.drawable.list_selector_background);
            setOnClickListener { startEditing(index) };
        };
        val whitelist = rule.mode == ContentFilterRule.Mode.WHITELIST;
        row.addView(TextView(context).apply {
            text = context.getString(if (whitelist) R.string.filter_mode_whitelist_short else R.string.filter_mode_blacklist_short);
            textSize = 10f;
            setTextColor(ContextCompat.getColor(context, R.color.white));
            setBackgroundResource(if (whitelist) R.drawable.background_pill_toggled else R.drawable.background_pill_pred);
            setPadding(8.dp(res), 2.dp(res), 8.dp(res), 2.dp(res));
        });
        row.addView(TextView(context).apply {
            text = if (rule.caseSensitive) "/${rule.pattern}/" else "/${rule.pattern}/i";
            typeface = Typeface.MONOSPACE;
            textSize = 13f;
            setTextColor(ContextCompat.getColor(context, R.color.white));
            maxLines = 1;
            ellipsize = TextUtils.TruncateAt.END;
            setPadding(10.dp(res), 0, 8.dp(res), 0);
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(TextView(context).apply {
            text = countText;
            textSize = 11f;
            setTextColor(ContextCompat.getColor(context, R.color.gray_ac));
        });
        row.addView(ImageButton(context).apply {
            setImageResource(R.drawable.ic_trash_18dp);
            setBackgroundResource(android.R.color.transparent);
            contentDescription = context.getString(R.string.delete);
            setPadding(10.dp(res), 10.dp(res), 4.dp(res), 10.dp(res));
            setOnClickListener {
                if (index < _rules.size) _rules.removeAt(index);
                schedulePreview(0);
            };
        });
        return row;
    }

    private fun loadSamples() {
        if (channelSamples != null) {
            if (_samples.isEmpty()) _textPreviewStatus.setText(R.string.filter_preview_empty)
            else _textPreviewStatus.visibility = View.GONE;
            return;
        }
        _textPreviewStatus.text = context.getString(R.string.filter_preview_loading);
        if (subscription == null) {
            _scope.launch {
                val cached = withContext(Dispatchers.IO) {
                    try { readPager(StateCache.instance.getSubscriptionCachePager(), 300) }
                    catch (e: Throwable) { Logger.w(TAG, "Failed to read cached subscription content", e); listOf() }
                };
                mergeSamples(cached);
                _textPreviewStatus.text = if (_samples.isEmpty()) context.getString(R.string.global_filter_preview_empty)
                    else context.getString(R.string.global_filter_preview_ready).replace("{count}", _samples.size.toString());
                schedulePreview(0);
            };
            return;
        }
        val url = subscription.channel.url;
        _scope.launch {
            val cached = withContext(Dispatchers.IO) {
                try { readPager(StateCache.instance.getChannelCachePager(url), 200) }
                catch (e: Throwable) { Logger.w(TAG, "Failed to read cached channel content", e); listOf() }
            };
            mergeSamples(cached);
            _textPreviewStatus.text = context.getString(R.string.filter_preview_loading_more).replace("{count}", _samples.size.toString());
            schedulePreview(0);

            val live = withContext(Dispatchers.IO) {
                try { readPager(StatePlatform.instance.getChannelContent(url), 90) }
                catch (e: Throwable) { Logger.w(TAG, "Failed to load channel content for filter preview", e); listOf() }
            };
            mergeSamples(live);
            _textPreviewStatus.text = if (_samples.isEmpty()) context.getString(R.string.filter_preview_empty)
                else context.getString(R.string.filter_preview_ready).replace("{count}", _samples.size.toString());
            schedulePreview(0);
        };
    }

    private fun mergeSamples(items: List<IPlatformContent>) {
        if (items.isEmpty()) return;
        val byUrl = LinkedHashMap<String, IPlatformContent>();
        for (item in _samples) byUrl[item.url] = item;
        for (item in items) byUrl[item.url] = item;
        _samples = byUrl.values.sortedByDescending { it.datetime?.toEpochSecond() ?: Long.MIN_VALUE };
    }

    private suspend fun readPager(pager: IPager<IPlatformContent>, max: Int): List<IPlatformContent> {
        val result = ArrayList<IPlatformContent>(pager.getResults());
        var pages = 1;
        while (result.size < max && pages < 10 && pager.hasMorePages()) {
            if (pager is IAsyncPager<*>) (pager as IAsyncPager<*>).nextPageAsync() else pager.nextPage();
            val page = pager.getResults();
            if (page.isEmpty()) break;
            result.addAll(page);
            pages++;
        }
        return result;
    }

    private data class PreviewRow(val title: CharSequence, val subtext: String, val hidden: Boolean, val dim: Boolean);

    private inner class PreviewAdapter : RecyclerView.Adapter<PreviewAdapter.Holder>() {
        private var _rows: List<PreviewRow> = listOf();

        fun setRows(rows: List<PreviewRow>) {
            _rows = rows;
            notifyDataSetChanged();
        }

        inner class Holder(root: LinearLayout, val title: TextView, val subtext: TextView) : RecyclerView.ViewHolder(root);

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val res = parent.context.resources;
            val root = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL;
                setPadding(0, 6.dp(res), 0, 6.dp(res));
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            };
            val title = TextView(parent.context).apply { textSize = 13f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; };
            val subtext = TextView(parent.context).apply { textSize = 11f; };
            root.addView(title);
            root.addView(subtext);
            return Holder(root, title, subtext);
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = _rows[position];
            val ctx = holder.itemView.context;
            holder.title.text = row.title;
            holder.title.setTextColor(ContextCompat.getColor(ctx, if (row.dim) R.color.gray_8c else R.color.white));
            holder.title.paintFlags = if (row.hidden) holder.title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                else holder.title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv();
            holder.subtext.text = row.subtext;
            holder.subtext.setTextColor(ContextCompat.getColor(ctx, if (row.hidden) R.color.pastel_red else R.color.gray_67));
        }

        override fun getItemCount(): Int = _rows.size;
    }

    companion object {
        private const val TAG = "ContentFiltersDialog";
    }
}
