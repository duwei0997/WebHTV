package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.setting.PlayQueue;
import com.fongmi.android.tv.setting.PlayQueueStore;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.ThemeColors;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 播放队列面板。
 *
 * <p>两种形态：
 * <ul>
 *   <li><b>手机（centered=false）</b>：原来的持久化队列视图——查看、拖拽排序、删除、切循环、
 *       点选播放；底部「加当前 / 加整季 / 清空」。</li>
 *   <li><b>电视（centered=true）</b>：改成「当前源剧集的勾选视图」——列出当前线路的全部集，
 *       默认勾选当前播放集之后的所有集；每行两个焦点位（勾选框 + 集名），勾选框按 OK 切换、
 *       集名按 OK 直接播放；底部「加已选 / 加全部」。遥控器用焦点描边高亮。</li>
 * </ul>
 *
 * <p>队列的顺位规则全部交给 {@link PlayQueue}，界面层不维护另一份下标。电视视图里的数据由
 * 播放页通过 {@link Listener} 提供，Dialog 不直接读播放器或剧集列表，避免和手机端数据来源耦合。
 */
public final class PlayQueueDialog {

    public interface Listener {

        /** 用户在队列里点选了某一项，应当立即播放它。 */
        void onPlayQueueEntry(PlayQueue.Entry entry);

        /**
         * 把当前正在播的这一条加入队列。
         *
         * <p>「当前在播什么」只有播放页知道，所以这件事由调用方做，面板只负责给出入口。
         * 加完返回 true 表示确实进去了，面板据此提示并刷新。
         */
        boolean onAddCurrentToQueue();

        /** 把当前源的全部剧集加入队列；返回真正加入的数量，0 表示没得加。 */
        int onAddSeasonToQueue();

        /** 电视勾选视图：当前源的全部剧集。默认空，手机端不重写。 */
        default List<PlayQueue.Entry> getQueueEpisodes() {
            return new ArrayList<>();
        }

        /** 电视勾选视图：当前正在播的剧集 URL，用于默认勾选「它之后的集」。默认空。 */
        @Nullable
        default String getCurrentEpisodeUrl() {
            return null;
        }

        /** 电视勾选视图：把勾选的条目加入队列；返回真正加入的数量。默认 0。 */
        default int onAddSelectedToQueue(List<PlayQueue.Entry> selected) {
            return 0;
        }
    }

    private final Context context;
    private final Listener listener;
    private final PlayQueue queue;
    private final List<PlayQueue.Entry> items = new ArrayList<>();
    private final boolean centered;

    // 电视勾选视图的数据与勾选状态
    private final List<PlayQueue.Entry> episodes = new ArrayList<>();
    private final Set<String> checked = new HashSet<>();
    private String currentUrl;

    @Nullable
    private Dialog dialog;
    private RecyclerView recyclerView;
    private TextView titleView;
    private TextView modeView;
    private TextView emptyView;

    private PlayQueueDialog(Context context, Listener listener, boolean centered) {
        this.context = context;
        this.listener = listener;
        this.queue = PlayQueueStore.get();
        this.centered = centered;
    }

    public static void show(Context context, Listener listener) {
        show(context, listener, false);
    }

    /**
     * centered=true 时用居中对话框（电视端遥控器更友好），并切换到当前源剧集的勾选视图；
     * 默认 false 保持原来的底部弹窗 + 持久化队列视图，手机端行为不变。
     */
    public static void show(Context context, Listener listener, boolean centered) {
        new PlayQueueDialog(context, listener, centered).show();
    }

    private void show() {
        dialog = centered ? new Dialog(context, R.style.Theme_WebHTV_LightDialog) : new BottomSheetDialog(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = ResUtil.dp2px(12);
        root.setPadding(padding, ResUtil.dp2px(10), padding, ResUtil.dp2px(6));

        root.addView(buildHeader());
        if (centered) {
            initEpisodeData();
            root.addView(buildEmpty());
            recyclerView = new RecyclerView(context);
            recyclerView.setLayoutManager(new LinearLayoutManager(context));
            recyclerView.setAdapter(new EpisodeAdapter());
            // 局部悬浮窗：列表给固定高度（屏高 40%），不再用 weight 撑满整屏。
            int listHeight = ResUtil.getScreenHeight(context) * 2 / 5;
            root.addView(recyclerView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listHeight));
            root.addView(buildEpisodeFooter());
        } else {
            root.addView(buildEmpty());
            recyclerView = new RecyclerView(context);
            recyclerView.setLayoutManager(new LinearLayoutManager(context));
            recyclerView.setAdapter(new QueueAdapter());
            root.addView(recyclerView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            root.addView(buildFooter());
        }

        dialog.setContentView(root);
        if (centered) dialog.setOnShowListener(ignored -> resizeCentered(dialog));
        dialog.show();
        if (centered) refreshEpisodes();
        else refresh();
    }

    /** 居中对话框的宽高与遮罩，照项目里 PlaybackPerformanceModal 的范式。 */
    private void resizeCentered(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = (int) (ResUtil.getScreenWidth(context) * 0.5f);
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        params.gravity = Gravity.CENTER;
        params.dimAmount = 0.6f;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.getDecorView().setPadding(0, 0, 0, 0);
        window.setAttributes(params);
        window.setLayout(params.width, params.height);
    }

    private View buildHeader() {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        titleView = new TextView(context);
        titleView.setTextSize(16);
        titleView.setTextColor(ThemeColors.onSurface(context));
        row.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 循环模式做成一个可点的标签，点一下在「顺序 / 列表 / 单集」之间轮换。
        // 电视端要能用方向键走到它：设焦点能力 + 焦点框，OK 键切换；放在标题右边紧邻，
        // 不推到最右，缩短和列表项之间的横向距离。
        modeView = new TextView(context);
        modeView.setTextSize(13);
        modeView.setTextColor(ThemeColors.action(context));
        modeView.setPadding(ResUtil.dp2px(10), ResUtil.dp2px(4), ResUtil.dp2px(10), ResUtil.dp2px(4));
        modeView.setFocusable(true);
        modeView.setBackground(focusDrawable());
        modeView.setOnClickListener(view -> cycleMode());
        modeView.setOnKeyListener((v, keyCode, event) -> {
            if (KeyUtil.isEnterKey(event) && event.getAction() == KeyEvent.ACTION_UP) {
                cycleMode();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modeLp.leftMargin = ResUtil.dp2px(12);
        row.addView(modeView, modeLp);

        // 剩余空间推到右侧，让标题 + 循环标签靠左，贴近列表项。
        View spacer = new View(context);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
        return row;
    }

    /** 切换循环模式（顺序 / 列表 / 单集），手机点按与电视 OK 共用。 */
    private void cycleMode() {
        queue.setMode(PlayQueue.cycleMode(queue.mode()));
        PlayQueueStore.save();
        if (centered) refreshEpisodes();
        else refresh();
    }

    /**
     * 空队列时的提示。
     *
     * <p>以前队列空着打开面板，只有标题和「清空队列」——看起来像坏了，用户也找不到
     * 添加的地方（添加原本只挂在播放页按钮的长按上，没有任何视觉提示）。这里既解释
     * 现状，也直接把添加入口放在眼前，而不是让用户去猜长按。
     */
    private TextView buildEmpty() {
        emptyView = new TextView(context);
        emptyView.setText(R.string.play_queue_empty_hint);
        emptyView.setTextSize(13);
        emptyView.setTextColor(ThemeColors.detail(context));
        emptyView.setPadding(0, ResUtil.dp2px(8), 0, ResUtil.dp2px(8));
        return emptyView;
    }

    private View buildFooter() {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        // 添加类动作用主色、放在左边；「清空」是破坏性操作，靠右并降到次要色，
        // 避免和添加挨在一起被误点。
        row.addView(action(R.string.play_queue_add_current, ThemeColors.accent(context), view -> addCurrent()));
        row.addView(action(R.string.play_queue_add_season, ThemeColors.accent(context), view -> addSeason()));
        View spacer = new View(context);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
        row.addView(action(R.string.play_queue_clear, ThemeColors.detail(context), view -> confirmClear()));
        return row;
    }

    /** 电视勾选视图的底部：「加已选 / 加全部 / 清空」三个按钮等间距横排。 */
    private View buildEpisodeFooter() {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView addSelected = action(R.string.play_queue_add_selected, ThemeColors.accent(context), view -> addSelected());
        TextView addAll = action(R.string.play_queue_add_all, ThemeColors.accent(context), view -> addSeason());
        TextView clear = action(R.string.play_queue_clear, ThemeColors.detail(context), view -> confirmClear());
        for (TextView button : new TextView[]{addSelected, addAll, clear}) {
            button.setGravity(Gravity.CENTER);
            row.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        return row;
    }

    private TextView action(int label, int color, View.OnClickListener listener) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextSize(14);
        view.setTextColor(color);
        view.setPadding(ResUtil.dp2px(8), ResUtil.dp2px(6), ResUtil.dp2px(8), ResUtil.dp2px(6));
        view.setOnClickListener(listener);
        view.setFocusable(true);
        view.setBackground(focusDrawable());
        return view;
    }

    /** 加入当前这一条。面板不自己判断「当前在播什么」，交给播放页回答。 */
    private void addCurrent() {
        if (listener.onAddCurrentToQueue()) {
            refresh();
            Notify.show(R.string.play_queue_added_current);
        } else {
            Notify.show(R.string.play_queue_unsupported);
        }
    }

    /** 加入当前源的全部剧集。 */
    private void addSeason() {
        int added = listener.onAddSeasonToQueue();
        if (added > 0) {
            if (centered) refreshEpisodes();
            else refresh();
            Notify.show(context.getString(R.string.play_queue_add_season_done, added));
        } else {
            Notify.show(R.string.play_queue_unsupported);
        }
    }

    /** 电视勾选视图：把勾选的集加入队列。 */
    private void addSelected() {
        List<PlayQueue.Entry> selected = new ArrayList<>();
        for (PlayQueue.Entry entry : episodes) {
            if (checked.contains(entry.url)) selected.add(entry);
        }
        if (selected.isEmpty()) {
            Notify.show(R.string.play_queue_empty);
            return;
        }
        int added = listener.onAddSelectedToQueue(selected);
        if (added > 0) {
            Notify.show(context.getString(R.string.play_queue_add_selected_done, added));
            dismiss();
        } else {
            Notify.show(R.string.play_queue_unsupported);
        }
    }

    private void confirmClear() {
        if (queue.isEmpty()) {
            Notify.show(R.string.play_queue_empty);
            return;
        }
        new MaterialAlertDialogBuilder(context)
                .setMessage(R.string.play_queue_clear_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    queue.clear();
                    PlayQueueStore.save();
                    Notify.show(R.string.play_queue_cleared);
                    if (centered) refreshEpisodes();
                    else refresh();
                })
                .show();
    }

    /** 把模型里的队列同步进列表并刷新文字（手机端）。 */
    private void refresh() {
        items.clear();
        items.addAll(queue.entries());
        if (recyclerView != null && recyclerView.getAdapter() != null) recyclerView.getAdapter().notifyDataSetChanged();
        if (titleView != null) titleView.setText(context.getString(R.string.play_queue_title));
        if (modeView != null) modeView.setText(context.getString(modeLabel(queue.mode())));
        // 空队列时列表没什么可看，换成一段带指引的说明；非空时把列表让出来。
        if (emptyView != null) emptyView.setVisibility(queue.isEmpty() ? View.VISIBLE : View.GONE);
        if (recyclerView != null) recyclerView.setVisibility(queue.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static int modeLabel(String mode) {
        return switch (PlayQueue.normalizeMode(mode)) {
            case PlayQueue.MODE_ALL -> R.string.play_queue_mode_all;
            case PlayQueue.MODE_ONE -> R.string.play_queue_mode_one;
            default -> R.string.play_queue_mode_off;
        };
    }

    private void dismiss() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    // ---------------- 电视勾选视图 ----------------

    /** 读取当前源剧集与当前播放集，并初始化勾选状态。 */
    private void initEpisodeData() {
        episodes.clear();
        checked.clear();
        List<PlayQueue.Entry> source = listener.getQueueEpisodes();
        if (source != null) {
            for (PlayQueue.Entry entry : source) {
                if (entry != null && !TextUtils.isEmpty(entry.url)) episodes.add(entry);
            }
        }
        currentUrl = listener.getCurrentEpisodeUrl();
        int currentIndex = -1;
        for (int i = 0; i < episodes.size(); i++) {
            if (!TextUtils.isEmpty(currentUrl) && currentUrl.equals(episodes.get(i).url)) {
                currentIndex = i;
                break;
            }
        }
        // 默认勾选当前播放集之后的所有集（不含当前集）；找不到当前集时勾选全部。
        for (int i = 0; i < episodes.size(); i++) {
            if (currentIndex < 0 || i > currentIndex) checked.add(episodes.get(i).url);
        }
    }

    private void refreshEpisodes() {
        if (titleView != null) titleView.setText(context.getString(R.string.play_queue_title));
        if (modeView != null) modeView.setText(context.getString(modeLabel(queue.mode())));
        boolean empty = episodes.isEmpty();
        if (emptyView != null) emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (recyclerView != null) recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (recyclerView != null && recyclerView.getAdapter() != null) recyclerView.getAdapter().notifyDataSetChanged();
        // 打开后面板后，把焦点落到第一个可勾选项的勾选框上。
        if (!empty) recyclerView.post(() -> {
            RecyclerView.ViewHolder holder = recyclerView.findViewHolderForAdapterPosition(0);
            if (holder != null && holder.itemView instanceof LinearLayout) {
                View first = ((LinearLayout) holder.itemView).getChildAt(0);
                if (first != null) first.requestFocus();
            }
        });
    }

    /** 程序化焦点描边：高亮到队列项时画一圈可见的边框，和底部菜单的焦点圈一个意思。 */
    private Drawable focusDrawable() {
        int stroke = ResUtil.dp2px(2);
        StateListDrawable drawable = new StateListDrawable();
        drawable.addState(new int[]{android.R.attr.state_focused}, new BorderDrawable(stroke, ThemeColors.accent(context)));
        drawable.addState(new int[]{}, new BorderDrawable(0, Color.TRANSPARENT));
        return drawable;
    }

    /** 只在聚焦时画边框的轻量 Drawable，避免跨 sourceSet 引用 leanback 专属 selector 资源。 */
    private static final class BorderDrawable extends Drawable {
        private final int stroke;
        private final int color;

        BorderDrawable(int stroke, int color) {
            this.stroke = stroke;
            this.color = color;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (stroke <= 0) return;
            int w = getBounds().width();
            int h = getBounds().height();
            android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(color);
            canvas.drawRect(stroke / 2f, stroke / 2f, w - stroke / 2f, h - stroke / 2f, paint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    /** 电视端当前源剧集的勾选列表。 */
    private final class EpisodeAdapter extends RecyclerView.Adapter<EpisodeAdapter.Holder> {

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int vPadding = ResUtil.dp2px(6);
            int hPadding = ResUtil.dp2px(8);
            row.setPadding(hPadding, vPadding, hPadding, vPadding);

            // 焦点框用均匀 padding 把内容包在正中间：每边留 4dp，连 2dp 描边≈比字形大 10px。
            // 两列间隔改用 margin，避免被勾选框的焦点框一起框进去。
            int boxPad = ResUtil.dp2px(4);
            int gap = ResUtil.dp2px(8) * 3; // 左右两列间隔约 3 个字符

            // 左列只放勾选框，不重复显示集名。
            TextView check = new TextView(context);
            check.setTextSize(18);
            check.setTextColor(ThemeColors.accent(context));
            check.setFocusable(true);
            check.setBackground(focusDrawable());
            check.setPadding(boxPad, boxPad, boxPad, boxPad);
            LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            checkLp.rightMargin = gap;
            row.addView(check, checkLp);

            TextView name = new TextView(context);
            name.setTextSize(15);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTextColor(ThemeColors.onSurface(context));
            name.setFocusable(true);
            name.setBackground(focusDrawable());
            name.setPadding(boxPad, boxPad, boxPad, boxPad);
            name.setMaxWidth(ResUtil.getScreenWidth(context) / 2);
            row.addView(name, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            return new Holder(row, check, name);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            PlayQueue.Entry entry = episodes.get(position);
            boolean isCurrent = !TextUtils.isEmpty(currentUrl) && currentUrl.equals(entry.url);
            holder.check.setText(checked.contains(entry.url) ? "☑" : "☐");
            holder.name.setText(isCurrent ? context.getString(R.string.play_queue_current) + " · " + entry.displayName() : entry.displayName());
            holder.name.setTextColor(isCurrent ? ThemeColors.accent(context) : ThemeColors.onSurface(context));

            // 勾选框：OK 键切换勾选；克隆点击行为，触摸也能用。
            View.OnClickListener toggle = view -> {
                if (checked.contains(entry.url)) checked.remove(entry.url);
                else checked.add(entry.url);
                notifyItemChanged(holder.getBindingAdapterPosition());
            };
            holder.check.setOnClickListener(toggle);
            holder.check.setOnKeyListener((v, keyCode, event) -> {
                if (KeyUtil.isEnterKey(event) && event.getAction() == KeyEvent.ACTION_UP) {
                    toggle.onClick(v);
                    return true;
                }
                return false;
            });

            // 集名：OK 键 / 点击直接播放该集并关闭面板。
            View.OnClickListener play = view -> {
                int index = holder.getBindingAdapterPosition();
                if (index < 0 || index >= episodes.size()) return;
                PlayQueue.Entry target = episodes.get(index);
                dismiss();
                listener.onPlayQueueEntry(target);
            };
            holder.name.setOnClickListener(play);
            holder.name.setOnKeyListener((v, keyCode, event) -> {
                if (KeyUtil.isEnterKey(event) && event.getAction() == KeyEvent.ACTION_UP) {
                    play.onClick(v);
                    return true;
                }
                return false;
            });
        }

        @Override
        public int getItemCount() {
            return episodes.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView check;
            final TextView name;

            Holder(@NonNull View itemView, TextView check, TextView name) {
                super(itemView);
                this.check = check;
                this.name = name;
            }
        }
    }

    // ---------------- 手机端持久化队列视图 ----------------

    /** 队列列表；每行显示名称与「正在播放」标记，长按进入拖拽排序。 */
    private final class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.Holder> {

        QueueAdapter() {
            ItemTouchHelper helper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
                @Override
                public boolean onMove(@NonNull RecyclerView parent, @NonNull RecyclerView.ViewHolder source, @NonNull RecyclerView.ViewHolder target) {
                    int from = source.getBindingAdapterPosition();
                    int to = target.getBindingAdapterPosition();
                    if (from < 0 || to < 0) return false;
                    if (!queue.move(from, to)) return false;
                    // 先把界面挪到新顺序，再让模型结果覆盖它，拖动过程才不会闪。
                    items.add(to, items.remove(from));
                    notifyItemMoved(from, to);
                    return true;
                }

                @Override
                public void onSwiped(@NonNull RecyclerView.ViewHolder holder, int direction) {
                }

                @Override
                public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                    super.clearView(recyclerView, viewHolder);
                    // 拖完后「当前项」的下标可能已经变了，要重画一次高亮，
                    // 否则「正在播放」会标在错的条目上。
                    PlayQueueStore.save();
                    refresh();
                }

                @Override
                public boolean isLongPressDragEnabled() {
                    return true;
                }
            });
            helper.attachToRecyclerView(recyclerView);
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int padding = ResUtil.dp2px(12);
            row.setPadding(padding, padding, padding, padding);

            TextView name = new TextView(context);
            name.setTextSize(15);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTextColor(ThemeColors.onSurface(context));
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            TextView remove = new TextView(context);
            remove.setText(R.string.play_queue_remove);
            remove.setTextSize(13);
            remove.setTextColor(ThemeColors.detail(context));
            row.addView(remove);

            return new Holder(row, name, remove);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            PlayQueue.Entry entry = items.get(position);
            boolean current = position == queue.currentIndex();
            // 正在播放的那一项加前缀并高亮，否则用户分不清当前进度。
            holder.name.setText(current ? context.getString(R.string.play_queue_current) + " · " + entry.displayName() : entry.displayName());
            // 正在播放的那一项：用主题的高亮色，而不是写死的浅蓝——写死色只在深色背景下好看。
            holder.name.setTextColor(current ? ThemeColors.accent(context) : ThemeColors.onSurface(context));
            holder.itemView.setOnClickListener(view -> {
                int index = holder.getBindingAdapterPosition();
                if (index < 0 || index >= items.size()) return;
                // 队列里点选 = 直接播放该项，并把它记成当前项。
                PlayQueue.Entry target = items.get(index);
                queue.setCurrent(target.url);
                PlayQueueStore.save();
                dismiss();
                listener.onPlayQueueEntry(target);
            });
            holder.remove.setOnClickListener(view -> {
                int index = holder.getBindingAdapterPosition();
                if (index < 0 || index >= items.size()) return;
                queue.remove(index);
                PlayQueueStore.save();
                Notify.show(R.string.play_queue_removed);
                refresh();
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class Holder extends RecyclerView.ViewHolder {

            final TextView name;
            final TextView remove;

            Holder(@NonNull View itemView, TextView name, TextView remove) {
                super(itemView);
                this.name = name;
                this.remove = remove;
            }
        }
    }
}
