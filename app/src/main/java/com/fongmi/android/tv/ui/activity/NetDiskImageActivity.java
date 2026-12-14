package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.viewbinding.ViewBinding;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityNetDiskImageBinding;
import com.fongmi.android.tv.netdisk.NetDiskUrl;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;

/** 全屏查看同目录下已筛选的网盘图片。 */
public class NetDiskImageActivity extends BaseActivity {

    private static final String EXTRA_ACCOUNT_ID = "accountId";
    private static final String EXTRA_PATHS = "paths";
    private static final String EXTRA_NAMES = "names";
    private static final String EXTRA_INDEX = "index";

    private ActivityNetDiskImageBinding mBinding;
    private String accountId;
    private ArrayList<String> paths;
    private ArrayList<String> names;
    private int index;

    /** paths/names 应是调用方同目录已筛选图片的等长、有序列表，index 为零基下标。 */
    public static void start(Context context, String accountId, ArrayList<String> paths, ArrayList<String> names, int index) {
        Intent intent = new Intent(context, NetDiskImageActivity.class);
        intent.putExtra(EXTRA_ACCOUNT_ID, accountId);
        intent.putStringArrayListExtra(EXTRA_PATHS, paths);
        intent.putStringArrayListExtra(EXTRA_NAMES, names);
        intent.putExtra(EXTRA_INDEX, index);
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    @Override
    protected boolean customWall() {
        return false;
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityNetDiskImageBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        accountId = getIntent().getStringExtra(EXTRA_ACCOUNT_ID);
        paths = getIntent().getStringArrayListExtra(EXTRA_PATHS);
        names = getIntent().getStringArrayListExtra(EXTRA_NAMES);
        index = savedInstanceState == null ? getIntent().getIntExtra(EXTRA_INDEX, 0)
                : savedInstanceState.getInt(EXTRA_INDEX, 0);
        if (accountId == null || accountId.isEmpty() || paths == null || paths.isEmpty()
                || names == null || names.size() != paths.size()) {
            finish();
            return;
        }
        if (index < 0 || index >= paths.size()) index = 0;
        showImage();
    }

    private void showImage() {
        Glide.with(this).clear(mBinding.image);
        String path = paths.get(index);
        int requestedIndex = index;
        mBinding.name.setText(names.get(index));
        mBinding.position.setText(getString(R.string.net_disk_image_position, index + 1, paths.size()));
        mBinding.hint.setText(R.string.net_disk_image_loading);
        mBinding.hint.setVisibility(View.VISIBLE);
        if (path == null || path.isEmpty()) {
            showLoadFailure();
            return;
        }
        String url = NetDiskUrl.toProxyUrl(Server.get().getAddress(true), accountId, path);
        if (url.isEmpty()) {
            showLoadFailure();
            return;
        }
        Glide.with(this)
                .load(url)
                .override(ResUtil.getScreenWidth(this), ResUtil.getScreenHeight(this))
                .fitCenter()
                .error(R.drawable.artwork)
                .listener(new RequestListener<Drawable>() {
                    @Override
                    public boolean onLoadFailed(@Nullable GlideException e, Object model,
                                                @NonNull Target<Drawable> target, boolean isFirstResource) {
                        if (index == requestedIndex) showLoadFailure();
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(@NonNull Drawable resource, Object model,
                                                   @NonNull Target<Drawable> target,
                                                   @NonNull DataSource dataSource,
                                                   boolean isFirstResource) {
                        if (index == requestedIndex) mBinding.hint.setVisibility(View.GONE);
                        return false;
                    }
                })
                .into(mBinding.image);
    }

    private void showLoadFailure() {
        mBinding.hint.setText(R.string.net_disk_image_load_failed);
        mBinding.hint.setVisibility(View.VISIBLE);
        mBinding.image.setImageResource(R.drawable.artwork);
    }

    private void showPrevious() {
        index = (index - 1 + paths.size()) % paths.size();
        showImage();
    }

    private void showNext() {
        index = (index + 1) % paths.size();
        showImage();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!isFinishing() && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT && paths != null && !paths.isEmpty()) {
                showPrevious();
                return true;
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT && paths != null && !paths.isEmpty()) {
                showNext();
                return true;
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                finish();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putInt(EXTRA_INDEX, index);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        // Glide.with(this) is invalid once Android has started destroying this Activity.
        // The Activity-bound RequestManager clears its requests with the lifecycle.
        super.onDestroy();
    }
}
