package com.github.tvbox.osc.ui.fragment;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.BounceInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.BaseLazyFragment;
import com.github.tvbox.osc.callback.ErrorCallback;
import com.github.tvbox.osc.callback.LoadingCallback;
import com.github.tvbox.osc.bean.AbsSortXml;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.activity.HomeActivity;
import com.github.tvbox.osc.ui.activity.FastSearchActivity;
import com.github.tvbox.osc.ui.activity.SearchActivity;
import com.github.tvbox.osc.ui.adapter.GridAdapter;
import com.github.tvbox.osc.ui.tv.widget.LoadMoreView;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.orhanobut.hawk.Hawk;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Stack;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.greenrobot.eventbus.EventBus;
import org.json.JSONException;
import org.json.JSONObject;
import com.github.tvbox.osc.util.ToastUtil;

/**
 * @author pj567
 * @date :2020/12/21
 * @description:
 */
public class GridFragment extends BaseLazyFragment {
    private MovieSort.SortData sortData = null;
    private TvRecyclerView mGridView;
    private SourceViewModel sourceViewModel;
    private GridAdapter gridAdapter;
    private int page = 1;
    private int prevPageBeforeRefresh = 1;
    private int maxPage = 1;
    private boolean isLoad = false;
    private boolean isRequesting = false;
    private int listRequestSeq;
    private boolean hasActionItems = false;
    private boolean isTop = true;
    private View focusedView = null;
    private float pullRefreshStartX;
    private float pullRefreshStartY;
    private boolean pullRefreshStartAtTop = false;
    private boolean pullRefreshReady = false;
    private int pullRefreshThreshold = 0;
    private View loadSirView = null;
    private View gridFilterHeader;
    private View btnFilterChip;
    private TextView tvFilterLabel;
    private android.widget.ImageView ivFilterIcon;
    private TextView tvActiveFilterTags;
    private TextView btnFilterReset;
    private TextView tvGridSummary;
    private com.github.tvbox.osc.ui.tv.widget.GridFilterPanel gridFilterPanel;
    private View filterReturnFocusView;

    private static class GridInfo{
        public String sortID="";
        public TvRecyclerView mGridView;
        public GridAdapter gridAdapter;
        public int page = 1;
        public int maxPage = 1;
        public boolean isLoad = false;
        public boolean hasActionItems = false;
        public View focusedView= null;
        public com.kingja.loadsir.core.LoadService loadService = null;
    }
    Stack<GridInfo> mGrids = new Stack<GridInfo>(); //ui栈

    public static GridFragment newInstance(MovieSort.SortData sortData) {
        return new GridFragment().setArguments(sortData);
    }

    public GridFragment setArguments(MovieSort.SortData sortData) {
        this.sortData = sortData;
        if (sortData != null) {
            Bundle args = new Bundle();
            args.putString("sort_data_json", new com.google.gson.Gson().toJson(sortData));
            super.setArguments(args);
        }
        return this;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (this.sortData == null && getArguments() != null) {
            String json = getArguments().getString("sort_data_json");
            if (json != null && !json.isEmpty()) {
                try {
                    this.sortData = new com.google.gson.Gson().fromJson(json, MovieSort.SortData.class);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    protected int getLayoutResID() {
        return R.layout.fragment_grid;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        TvRecyclerView gridView = view.findViewById(R.id.mGridView);
        if (gridView != null && gridView.getLayoutManager() == null) {
            gridView.setLayoutManager(new com.github.tvbox.osc.ui.tv.widget.SafeLinearLayoutManager(mContext, 1, false));
        }
    }

    @Override
    protected void init() {
        initView();
        initViewModel();
        initData();
    }

    private void changeView(String id,Boolean isFolder){
        if(isFolder){
            this.sortData.flag =style==null?"1":"2"; // 修改sortData.flag
        }else {
            this.sortData.flag ="2"; // 修改sortData.flag
        }
        initView();
        this.sortData.id =id; // 修改sortData.id为新的ID
        initViewModel();
        initData();
    }
    public boolean isFolederMode(){ return (getUITag() =='1'); }
    // 获取当前页面UI的显示模式 ‘0’ 正常模式 '1' 文件夹模式 '2' 显示缩略图的文件夹模式
    public char getUITag(){
        return (sortData == null || sortData.flag == null || sortData.flag.length() ==0 || style!=null) ?  '0' : sortData.flag.charAt(0);
    }
    // 是否允许聚合搜索 sortData.flag的第二个字符为‘1’时允许聚搜
    public boolean enableFastSearch(){  return sortData == null || sortData.flag == null || sortData.flag.length() < 2 || (sortData.flag.charAt(1) == '1'); }
    // 保存当前页面
    private void saveCurrentView(){
        if(this.mGridView == null || this.sortData == null) return;
        GridInfo info = new GridInfo();
        info.sortID = this.sortData.id;
        info.mGridView = this.mGridView;
        info.gridAdapter = this.gridAdapter;
        info.page = this.page;
        info.maxPage = this.maxPage;
        info.isLoad = this.isLoad;
        info.hasActionItems = this.hasActionItems;
        info.focusedView = this.focusedView;
        info.loadService = this.mLoadService;
        this.mGrids.push(info);
    }
    public boolean hasVisibleFilterChip() {
        return gridFilterHeader != null
                && gridFilterHeader.getVisibility() == View.VISIBLE
                && btnFilterChip != null
                && btnFilterChip.getVisibility() == View.VISIBLE
                && btnFilterChip.isFocusable();
    }

    public boolean isFilterPanelVisible() {
        return gridFilterPanel != null && gridFilterPanel.isPanelVisible();
    }

    public void toggleFilterPanel(View returnFocus) {
        if (isFilterPanelVisible()) {
            closeFilterPanel(true);
        } else {
            openFilterPanel(returnFocus);
        }
    }

    private void applyGridColumns(boolean drawerOpen) {
        if (mGridView == null || isFolederMode()) return;
        RecyclerView.LayoutManager lm = mGridView.getLayoutManager();
        if (lm instanceof V7GridLayoutManager) {
            V7GridLayoutManager glm = (V7GridLayoutManager) lm;
            int targetSpan = drawerOpen ? 5 : 7;
            if (glm.getSpanCount() != targetSpan) {
                glm.setSpanCount(targetSpan);
            }
        }
        int leftPad = me.jessyan.autosize.utils.AutoSizeUtils.mm2px(mContext, drawerOpen ? 16 : 36);
        if (mGridView.getPaddingLeft() != leftPad) {
            mGridView.setPadding(leftPad, mGridView.getPaddingTop(), mGridView.getPaddingRight(), mGridView.getPaddingBottom());
        }
        mGridView.requestLayout();
    }

    public void openFilterPanel(View returnFocus) {
        if (sortData == null || sortData.filters == null || sortData.filters.isEmpty() || gridFilterPanel == null) {
            return;
        }
        filterReturnFocusView = returnFocus != null ? returnFocus : btnFilterChip;
        gridFilterPanel.setData(sortData);
        gridFilterPanel.setOnChange(() -> {
            toggleFilterColor();
            updateFilterChipState();
            refreshForFilter();
        });
        gridFilterPanel.setOnUpOut(() -> {
            if (btnFilterChip != null) {
                btnFilterChip.requestFocus();
            }
        });
        gridFilterPanel.setOnDownOut(null);
        gridFilterPanel.setOnRightOut(this::focusPosterGrid);
        applyGridColumns(true);
        gridFilterPanel.showPanel();
        updateFilterChipState();
    }

    public void closeFilterPanel(boolean restoreFocus) {
        if (gridFilterPanel == null || !gridFilterPanel.isPanelVisible()) {
            return;
        }
        View target = filterReturnFocusView;
        filterReturnFocusView = null;
        gridFilterPanel.hidePanel();
        applyGridColumns(false);
        updateFilterChipState();
        if (restoreFocus) {
            if (target != null
                    && target.isAttachedToWindow()
                    && target.isFocusable()
                    && target.getVisibility() == View.VISIBLE) {
                target.requestFocus();
            } else if (btnFilterChip != null
                    && btnFilterChip.isFocusable()
                    && btnFilterChip.getVisibility() == View.VISIBLE) {
                btnFilterChip.requestFocus();
            }
        }
    }

    public void updateFilterChipState() {
        if (btnFilterChip == null) return;
        boolean open = isFilterPanelVisible();
        List<String> labels = (sortData != null)
                ? sortData.getSelectedFilterLabels() : java.util.Collections.emptyList();
        int count = labels.size();
        if (tvFilterLabel != null) {
            tvFilterLabel.setText(open ? "收起筛选" : "筛选");
        }
        if (ivFilterIcon != null) {
            float targetRot = open ? 180f : 0f;
            if (com.github.tvbox.osc.util.MotionHelper.isReduceMotion()) {
                ivFilterIcon.animate().cancel();
                ivFilterIcon.setRotation(targetRot);
            } else if (Math.abs(ivFilterIcon.getRotation() - targetRot) > 0.5f) {
                ivFilterIcon.animate().cancel();
                ivFilterIcon.animate().rotation(targetRot).setDuration(180L).start();
            }
        }
        btnFilterChip.setSelected(open || count > 0);
        if (count > 0) {
            if (tvActiveFilterTags != null) {
                tvActiveFilterTags.setVisibility(View.VISIBLE);
                tvActiveFilterTags.setText(android.text.TextUtils.join(" · ", labels));
            }
            if (btnFilterReset != null) {
                btnFilterReset.setVisibility(View.VISIBLE);
            }
        } else {
            if (tvActiveFilterTags != null) {
                tvActiveFilterTags.setVisibility(View.GONE);
            }
            if (btnFilterReset != null) {
                btnFilterReset.setVisibility(View.GONE);
            }
        }
    }

    private void updateGridSummary() {
        if (tvGridSummary == null) return;
        int count = (gridAdapter != null && gridAdapter.getData() != null) ? gridAdapter.getData().size() : 0;
        if (count <= 0) {
            tvGridSummary.setVisibility(View.GONE);
            return;
        }
        tvGridSummary.setVisibility(View.VISIBLE);
        tvGridSummary.setText((maxPage > 1 && page <= maxPage) ? ("已加载 " + count + " 部") : ("共 " + count + " 部"));
    }

    // 丢弃当前页面，将页面还原成上一个保存的页面
    public boolean focusFirstItem() {
        if (hasVisibleFilterChip()) {
            btnFilterChip.requestFocus();
            return true;
        }
        return focusPosterGrid();
    }

    private boolean focusPosterGrid() {
        if (!isAdded() || mGridView == null || gridAdapter == null || gridAdapter.getItemCount() == 0) {
            return false;
        }
        if (focusedView != null && focusedView.getParent() == mGridView && focusedView.isAttachedToWindow()) {
            focusedView.requestFocus();
            return true;
        }
        mGridView.setSelectedPosition(0);
        RecyclerView.LayoutManager lm = mGridView.getLayoutManager();
        View item = lm != null ? lm.findViewByPosition(0) : null;
        if (item != null) {
            item.requestFocus();
            return true;
        }
        mGridView.post(() -> {
            if (isAdded() && mGridView != null && mGridView.getLayoutManager() != null) {
                View first = mGridView.getLayoutManager().findViewByPosition(0);
                if (first != null) {
                    first.requestFocus();
                } else {
                    mGridView.requestFocus();
                }
            }
        });
        return true;
    }

    public boolean restoreView(){
        if(mGrids.empty()) return false;
        this.showSuccess();
        ((ViewGroup) mGridView.getParent()).removeView(this.mGridView); // 重父窗口移除当前控件
        GridInfo info = mGrids.pop();// 还原上次保存的控件
        if (this.sortData != null) {
            this.sortData.id = info.sortID;
        }
        this.mGridView = info.mGridView;
        this.gridAdapter = info.gridAdapter;
        this.page = info.page;
        this.maxPage = info.maxPage;
        this.isLoad = info.isLoad;
        this.hasActionItems = info.hasActionItems;
        this.focusedView = info.focusedView;
        if (info.loadService != null) {
            this.mLoadService = info.loadService;
        }
        this.mGridView.setVisibility(View.VISIBLE);
//        if(this.focusedView != null){ this.focusedView.requestFocus(); }
        if(mGridView != null) mGridView.requestFocus();
        return true;
    }

    private ImgUtil.Style style;
    // 更改当前页面
    private void createView() {
        this.saveCurrentView(); // 保存当前页面
        if(mGridView == null){ // 从layout中拿view
            mGridView = findViewById(R.id.mGridView);
        }else{ // 复制当前view
            TvRecyclerView v3 = new TvRecyclerView(this.mContext);
            int spacing = me.jessyan.autosize.utils.AutoSizeUtils.mm2px(mContext, 16);
            v3.setSpacingWithMargins(spacing, spacing);
            v3.setLayoutParams(mGridView.getLayoutParams());
            v3.setPadding(mGridView.getPaddingLeft(), mGridView.getPaddingTop(), mGridView.getPaddingRight(), mGridView.getPaddingBottom());
            v3.setClipToPadding(mGridView.getClipToPadding());
            v3.setClipChildren(false);
            ((ViewGroup) mGridView.getParent()).addView(v3);
            mGridView.setVisibility(View.GONE);
            mGridView = v3;
            mGridView.setVisibility(View.VISIBLE);
        }
        mGridView.setHasFixedSize(true);
        style=ImgUtil.initStyle();
        gridAdapter = new GridAdapter(isFolederMode(), style);
        this.page =1;
        this.maxPage =1;
        this.isLoad = false;
    }

    private void initView() {
        this.createView();
        if(isFolederMode()){
            mGridView.setLayoutManager(new com.github.tvbox.osc.ui.tv.widget.SafeLinearLayoutManager(this.mContext, 1, false));
        }else{
        // 90/10 影院网格：7 列精致 2:3 竖海报（156mm 宽 × 7 + 间距在 1280mm 画布内完整舒展）。
        int spanCount = 7;
            if (spanCount == 1) {
                mGridView.setLayoutManager(new com.github.tvbox.osc.ui.tv.widget.SafeLinearLayoutManager(mContext, spanCount, false));
            } else {
                mGridView.setLayoutManager(new com.github.tvbox.osc.ui.tv.widget.SafeGridLayoutManager(mContext, spanCount));
            }
        }
        mGridView.setAdapter(gridAdapter);
        mGridView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                if (getActivity() instanceof HomeActivity) {
                    ((HomeActivity) getActivity()).setTopBarScrolled(recyclerView.canScrollVertically(-1));
                }
            }
        });
        gridFilterHeader = findViewById(R.id.gridFilterHeader);
        btnFilterChip = findViewById(R.id.btnGridFilterChip);
        tvFilterLabel = findViewById(R.id.tvGridFilterLabel);
        ivFilterIcon = findViewById(R.id.ivGridFilterIcon);
        tvActiveFilterTags = findViewById(R.id.tvActiveFilterTags);
        btnFilterReset = findViewById(R.id.btnGridFilterReset);
        tvGridSummary = findViewById(R.id.tvGridSummary);
        gridFilterPanel = findViewById(R.id.gridFilterPanel);
        boolean hasFilters = sortData != null && sortData.filters != null && !sortData.filters.isEmpty();
        if (hasFilters) {
            if (gridFilterHeader != null) gridFilterHeader.setVisibility(View.VISIBLE);
            mGridView.setPadding(
                    mGridView.getPaddingLeft(),
                    me.jessyan.autosize.utils.AutoSizeUtils.mm2px(mContext, 6),
                    mGridView.getPaddingRight(),
                    mGridView.getPaddingBottom());
            if (btnFilterChip != null) {
                btnFilterChip.setVisibility(View.VISIBLE);
                btnFilterChip.setFocusable(true);
                btnFilterChip.setClickable(true);
                btnFilterChip.setOnFocusChangeListener((v, hasFocus) ->
                        com.github.tvbox.osc.util.MotionHelper.applyFocusScale(v, hasFocus));
                btnFilterChip.setOnClickListener(v -> toggleFilterPanel(btnFilterChip));
                btnFilterChip.setOnKeyListener((v, keyCode, event) -> {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        if (getActivity() instanceof HomeActivity) {
                            ((HomeActivity) getActivity()).focusSelectedCategoryTab();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (isFilterPanelVisible()) {
                            gridFilterPanel.focusFirstFilter();
                        } else {
                            focusPosterGrid();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        if (btnFilterReset != null && btnFilterReset.getVisibility() == View.VISIBLE) {
                            btnFilterReset.requestFocus();
                        } else if (isFilterPanelVisible()) {
                            focusPosterGrid();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        return true;
                    }
                    return false;
                });
            }
            if (btnFilterReset != null) {
                btnFilterReset.setOnFocusChangeListener((v, hasFocus) ->
                        com.github.tvbox.osc.util.MotionHelper.applyFocusScale(v, hasFocus));
                btnFilterReset.setOnClickListener(v -> {
                    if (sortData != null && sortData.filterSelect != null) {
                        sortData.filterSelect.clear();
                    }
                    if (isFilterPanelVisible()) {
                        gridFilterPanel.refreshSelectionStates();
                    }
                    toggleFilterColor();
                    updateFilterChipState();
                    refreshForFilter();
                    if (btnFilterChip != null) {
                        btnFilterChip.requestFocus();
                    }
                });
                btnFilterReset.setOnKeyListener((v, keyCode, event) -> {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        if (btnFilterChip != null) {
                            btnFilterChip.requestFocus();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        if (isFilterPanelVisible()) {
                            focusPosterGrid();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        if (getActivity() instanceof HomeActivity) {
                            ((HomeActivity) getActivity()).focusSelectedCategoryTab();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (isFilterPanelVisible()) {
                            gridFilterPanel.focusFirstFilter();
                        } else {
                            focusPosterGrid();
                        }
                        return true;
                    }
                    return false;
                });
            }
            updateFilterChipState();
        } else {
            if (gridFilterHeader != null) gridFilterHeader.setVisibility(View.GONE);
            if (gridFilterPanel != null) gridFilterPanel.setVisibility(View.GONE);
            mGridView.setPadding(
                    mGridView.getPaddingLeft(),
                    me.jessyan.autosize.utils.AutoSizeUtils.mm2px(mContext, 74),
                    mGridView.getPaddingRight(),
                    mGridView.getPaddingBottom());
        }
        updateGridSummary();

        gridAdapter.setOnLoadMoreListener(new BaseQuickAdapter.RequestLoadMoreListener() {
            @Override
            public void onLoadMoreRequested() {
                if (isRequesting || sortData == null) return;
                isRequesting = true;
                gridAdapter.setEnableLoadMore(true);
                listRequestSeq = sourceViewModel.getList(sortData, page);
            }
        }, mGridView);
        mGridView.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
                com.github.tvbox.osc.util.MotionHelper.applyFocusScale(itemView, false);
                if (itemView != null) {
                    View frame = itemView.findViewById(R.id.mItemFrame);
                    if (frame != null) frame.animate().alpha(0.78f).setDuration(140L).start();
                }
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
                focusedView = itemView;
                com.github.tvbox.osc.util.MotionHelper.applyFocusScale(itemView, true);
                if (itemView != null) {
                    View frame = itemView.findViewById(R.id.mItemFrame);
                    if (frame != null) frame.animate().alpha(1.0f).setDuration(140L).start();
                }
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {

            }
        });
        mGridView.setOnInBorderKeyEventListener(new TvRecyclerView.OnInBorderKeyEventListener() {
            @Override
            public boolean onInBorderKeyEvent(int direction, View focused) {
                if (direction == View.FOCUS_LEFT && isFilterPanelVisible()) {
                    gridFilterPanel.focusLastOrFirstFilter();
                    return true;
                }
                if (direction == View.FOCUS_UP) {
                    if (hasVisibleFilterChip()) {
                        btnFilterChip.requestFocus();
                        return true;
                    }
                    if (getActivity() instanceof HomeActivity) {
                        ((HomeActivity) getActivity()).focusSelectedCategoryTab();
                        return true;
                    }
                }
                return false;
            }
        });
        gridAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                Movie.Video video = gridAdapter.getData().get(position);
                if (video != null) {
                    if (video.action != null) {
                        sourceViewModel.action(video.sourceKey, video.action);
                        return;
                    }
                    Bundle bundle = new Bundle();
                    bundle.putString("id", video.id);
                    bundle.putString("sourceKey", video.sourceKey);
                    bundle.putString("title", video.name);
                    if( video.tag !=null && (video.tag.equals("folder") || video.tag.equals("cover"))){
                        focusedView = view;
                        if(("12".indexOf(getUITag()) != -1)){
                            changeView(video.id,video.tag.equals("folder"));
                        }else {
                            changeView(video.id,false);
                        }
                    }
                    else{
                        if(video.id == null || video.id.isEmpty() || video.id.startsWith("msearch:")){
                            if(Hawk.get(HawkConfig.FAST_SEARCH_MODE, true) && enableFastSearch()){
                                jumpActivity(FastSearchActivity.class, bundle);
                            }else {
                                jumpActivity(SearchActivity.class, bundle);
                            }
                        }else {
                            bundle.putString("picture", video.pic);
                            jumpActivity(DetailActivity.class, bundle);
                        }
                    }

                }
            }
        });
        gridAdapter.setOnItemLongClickListener(new BaseQuickAdapter.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                Movie.Video video = gridAdapter.getData().get(position);
                if (video != null) {
                    Bundle bundle = new Bundle();
                    bundle.putString("id", video.id);
                    bundle.putString("sourceKey", video.sourceKey);
                    bundle.putString("title", video.name);
                    jumpActivity(FastSearchActivity.class, bundle);
                }
                return true;
            }
        });
        gridAdapter.setLoadMoreView(new LoadMoreView());
        setLoadSir2(mGridView);
        initPullRefresh();
    }

    private void initPullRefresh() {
        pullRefreshThreshold = ViewConfiguration.get(mContext).getScaledTouchSlop() * 6;
        mGridView.addOnItemTouchListener(new RecyclerView.OnItemTouchListener() {
            @Override
            public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent event) {
                return handlePullRefreshTouch(rv, event);
            }

            @Override
            public void onTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent event) {
            }

            @Override
            public void onRequestDisallowInterceptTouchEvent(boolean disallowIntercept) {
            }
        });
        loadSirView = (View) mGridView.getParent();
        if (loadSirView != null) {
            loadSirView.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    return handlePullRefreshTouch(v, event);
                }
            });
        }
    }

    private void bindPullRefreshTouch(View view) {
        if (view == null || view == mGridView) return;
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return handlePullRefreshTouch(v, event);
            }
        });
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                bindPullRefreshTouch(group.getChildAt(i));
            }
        }
    }

    private boolean handlePullRefreshTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pullRefreshStartX = event.getX();
                pullRefreshStartY = event.getY();
                pullRefreshStartAtTop = !view.canScrollVertically(-1);
                pullRefreshReady = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float diffX = Math.abs(event.getX() - pullRefreshStartX);
                float diffY = event.getY() - pullRefreshStartY;
                pullRefreshReady = pullRefreshStartAtTop && diffY > pullRefreshThreshold && diffY > diffX;
                break;
            case MotionEvent.ACTION_UP:
                if (pullRefreshReady) {
                    pullRefreshReady = false;
                    forceRefresh();
                    return true;
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                pullRefreshReady = false;
                break;
        }
        return false;
    }

    @Override
    protected void showEmpty() {
        super.showEmpty();
        bindPullRefreshTouch(loadSirView);
    }

    private void initViewModel() {
        if(sourceViewModel != null) { return;}
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        sourceViewModel.listResult.observe(this, new Observer<AbsXml>() {
            @Override
            public void onChanged(AbsXml absXml) {
                if (absXml != null && absXml.requestSeq != 0 && absXml.requestSeq != listRequestSeq) {
                    LOG.i("echo-list ignore stale result seq=" + absXml.requestSeq + " current=" + listRequestSeq);
                    return;
                }
                isRequesting = false;
                if (absXml != null && absXml.movie != null && absXml.movie.videoList != null && absXml.movie.videoList.size() > 0) {
                    if (page == 1) {
                        showSuccess();
                        isLoad = true;
                        hasActionItems = hasActionVideo(absXml.movie.videoList);
                        gridAdapter.setNewData(absXml.movie.videoList);
                    } else {
                        java.util.Set<String> seenIds = new java.util.HashSet<>();
                        for (Movie.Video existing : gridAdapter.getData()) {
                            if (existing != null) {
                                seenIds.add((existing.sourceKey == null ? "" : existing.sourceKey) + "|" + (existing.id == null ? "" : existing.id) + "|" + (existing.name == null ? "" : existing.name));
                            }
                        }
                        java.util.List<Movie.Video> fresh = new java.util.ArrayList<>();
                        for (Movie.Video v : absXml.movie.videoList) {
                            if (v == null) continue;
                            String k = (v.sourceKey == null ? "" : v.sourceKey) + "|" + (v.id == null ? "" : v.id) + "|" + (v.name == null ? "" : v.name);
                            if (seenIds.add(k)) {
                                fresh.add(v);
                            }
                        }
                        if (fresh.isEmpty()) {
                            gridAdapter.loadMoreEnd();
                            gridAdapter.setEnableLoadMore(false);
                            return;
                        }
                        hasActionItems = hasActionItems || hasActionVideo(fresh);
                        gridAdapter.addData(fresh);
                    }
                    page++;
                    maxPage = absXml.movie.pagecount;
                    updateGridSummary();
                    if (maxPage>0 && page > maxPage) {
                        gridAdapter.loadMoreEnd();
                        gridAdapter.setEnableLoadMore(false);
                        if(page>2)ToastUtil.error(getContext(), "没有更多了");
                    }else {
                        gridAdapter.loadMoreComplete();
                        gridAdapter.setEnableLoadMore(true);
                    }
                } else {
                    if (page == 1) {
                        boolean keepOldList = gridAdapter != null && gridAdapter.getData() != null && !gridAdapter.getData().isEmpty();
                        if (absXml != null && absXml.failed && keepOldList) {
                            showSuccess();
                            if (page == 1 && prevPageBeforeRefresh > 1) {
                                page = prevPageBeforeRefresh;
                            }
                            ToastUtil.error(getContext(), "筛选结果加载失败，已保留当前列表");
                            gridAdapter.loadMoreComplete();
                            gridAdapter.setEnableLoadMore(true);
                            updateGridSummary();
                            return;
                        }
                        hasActionItems = false;
                        if (absXml == null || absXml.failed) {
                            updateGridSummary();
                            showErrorState();
                        } else {
                            if (gridAdapter != null) {
                                gridAdapter.setNewData(new ArrayList<>());
                            }
                            updateGridSummary();
                            showEmpty();
                        }
                    } else if (absXml != null && absXml.failed) {
                        ToastUtil.error(getContext(), "加载失败，请稍后重试");
                        gridAdapter.loadMoreFail();
                        return;
                    } else if(page > 2){// 只有一页数据时不提示
                        ToastUtil.error(getContext(), "没有更多了");
                    }
                    gridAdapter.loadMoreEnd();
                    gridAdapter.setEnableLoadMore(false);
                }
            }
        });
        sourceViewModel.sortError.observe(this, new Observer<AbsSortXml>() {
            @Override
            public void onChanged(AbsSortXml failed) {
                SourceBean home = ApiConfig.get().getHomeSourceBean();
                if (failed == null || home == null || failed.sourceKey == null || !failed.sourceKey.equals(home.getKey())) {
                    return;
                }
                isRequesting = false;
                if (page == 1) {
                    showErrorState();
                }
            }
        });
        sourceViewModel.actionResult.observe(this, new Observer<JSONObject>() {
            @Override
            public void onChanged(JSONObject jsonObject) {
                if (jsonObject == null) return;
                String msg = jsonObject.optString("msg");
                if (!msg.isEmpty()) {
                    ToastUtil.info(getContext(), msg);
                    forceRefresh();
                }
            }
        });
    }

    public boolean isLoad() {
        return isLoad || !mGrids.empty(); //如果有缓存页的话也可以认为是加载了数据的
    }

    public boolean isRequesting() {
        return isRequesting;
    }

    public boolean shouldReloadOnSelect() {
        return !isRequesting && mGrids.empty() && (hasActionItems || !isLoad);
    }

    private void initData() {
        LoadingCallback.bindRetry(this, this::forceRefresh);
        boolean keepVisibleList = page == 1
                && gridAdapter != null
                && gridAdapter.getData() != null
                && !gridAdapter.getData().isEmpty();
        if (!keepVisibleList) {
            showLoading();
        }
        isRequesting = true;
        isLoad = false;
        hasActionItems = false;
        scrollTop();
        toggleFilterColor();
        listRequestSeq = sourceViewModel.getList(sortData, page);
    }

    @Override
    public void onDestroyView() {
        LoadingCallback.unbindRetry(this);
        super.onDestroyView();
    }

    private boolean hasActionVideo(List<Movie.Video> videos) {
        if (videos == null) return false;
        for (Movie.Video video : videos) {
            if (video != null && video.action != null) return true;
        }
        return false;
    }

    public void toggleFilterColor() {
        if (sortData!=null && sortData.filters != null && !sortData.filters.isEmpty()) {
            int count = sortData.filterSelectCount();
            EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_FILTER_CHANGE, count));
        }
    }

    public boolean isTop() {
        return isTop;
    }

    public void scrollTop() {
        isTop = true;
        if (mGridView == null) return;
        mGridView.scrollToPosition(0);
    }

    // 筛选面板展开/收起状态监听（用于 tab 图标切换等）
    public MovieSort.SortData getSortData() {
        return sortData;
    }

    public void showFilter() {
        toggleFilterPanel(btnFilterChip);
    }

    private void showErrorState() {
        ErrorCallback.bind(getContext(), "内容加载失败", "当前来源暂时不可用", "重试", "更换来源", "",
                new ErrorCallback.ErrorActionListener() {
                    @Override
                    public void onPrimary() {
                        forceRefresh();
                    }

                    @Override
                    public void onSecondary() {
                        if (getActivity() instanceof HomeActivity) {
                            ((HomeActivity) getActivity()).showSiteSwitch();
                        }
                    }
                });
        showError();
    }

    public void forceRefresh() {
        if (mGridView == null || gridAdapter == null || sourceViewModel == null) return;
        prevPageBeforeRefresh = Math.max(1, page);
        page = 1;
        initData();
    }

    /**
     * 筛选选中后刷新列表。已有海报时 initData() 不会盖 Loading，避免看起来像“点了没反应”。
     */
    public void refreshForFilter() {
        forceRefresh();
    }
}
