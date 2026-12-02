package com.fongmi.android.tv.ui.custom;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.setting.PlayerSetting;

/** 手机控制层局部黑底。50 是物理像素；圆角与 TV 一样使用 28dp。 */
public final class MobileControlBackground extends Drawable {
    private final ViewGroup root;
    private final View top;
    private final View bottom;
    private final TextView audio;
    private final View progress;
    private final GradientDrawable topPanel = new GradientDrawable();
    private final GradientDrawable bottomPanel = new GradientDrawable();
    private final Rect rect = new Rect();

    private MobileControlBackground(ViewGroup root, View top, View bottom, TextView audio, View seek) {
        this.root = root;
        this.top = top;
        this.bottom = bottom;
        this.audio = audio;
        View timeBar = seek.findViewById(R.id.timeBar);
        this.progress = timeBar == null ? seek : timeBar;
        int color = (PlayerSetting.getControlAlphaValue() << 24) | 0x001F1F1F;
        float radius = 28 * root.getResources().getDisplayMetrics().density;
        topPanel.setColor(color);
        bottomPanel.setColor(color);
        topPanel.setCornerRadii(new float[]{0, 0, 0, 0, radius, radius, radius, radius});
        bottomPanel.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
    }

    public static void apply(ViewGroup root, View top, View bottom, TextView audio, View seek) {
        root.setBackground(new MobileControlBackground(root, top, bottom, audio, seek));
    }

    private void boundsInRoot(View view) {
        view.getDrawingRect(rect);
        root.offsetDescendantRectToMyCoords(view, rect);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (top.getVisibility() == View.VISIBLE && audio.getHeight() > 0) {
            boundsInRoot(audio);
            int textBottom = rect.top + audio.getTotalPaddingTop();
            if (audio.getLayout() != null && audio.getLayout().getLineCount() > 0) {
                textBottom += audio.getLayout().getLineBottom(audio.getLayout().getLineCount() - 1);
            } else {
                textBottom = rect.bottom;
            }
            topPanel.setBounds(0, 0, root.getWidth(), Math.min(root.getHeight(), textBottom + 50));
            topPanel.draw(canvas);
        }
        if (bottom.getVisibility() == View.VISIBLE && progress.getHeight() > 0) {
            boundsInRoot(progress);
            bottomPanel.setBounds(0, Math.max(0, rect.top - 50), root.getWidth(), root.getHeight());
            bottomPanel.draw(canvas);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        topPanel.setAlpha(alpha);
        bottomPanel.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        topPanel.setColorFilter(colorFilter);
        bottomPanel.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
