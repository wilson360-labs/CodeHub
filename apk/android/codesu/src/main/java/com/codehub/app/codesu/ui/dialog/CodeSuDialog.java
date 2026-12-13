package com.codehub.app.codesu.ui.dialog;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.codehub.app.codesu.R;

/**
 * Shared dialog card for CodeHub/CodeSu: icon, title, message, optional custom
 * content and up to three styled actions (primary, secondary, danger).
 */
public class CodeSuDialog extends Dialog {

    private String titleText;
    private String messageText;
    private int iconRes = 0;
    private android.graphics.drawable.Drawable iconDrawable;
    private View contentView;

    private String primaryLabel;
    private Runnable primaryAction;
    private boolean primaryKeepsOpen;
    private String secondaryLabel;
    private Runnable secondaryAction;
    private String dangerLabel;
    private Runnable dangerAction;
    private Runnable cancelAction;

    public CodeSuDialog(@NonNull Context context) {
        super(context);
    }

    public CodeSuDialog title(String title) {
        this.titleText = title;
        return this;
    }

    public CodeSuDialog message(String message) {
        this.messageText = message;
        return this;
    }

    public CodeSuDialog icon(int drawableRes) {
        this.iconRes = drawableRes;
        return this;
    }

    /** Uses a drawable that is not part of the resources (for example an app icon). */
    public CodeSuDialog iconDrawable(@Nullable android.graphics.drawable.Drawable drawable) {
        this.iconDrawable = drawable;
        return this;
    }

    /** Adds a custom block (list, code block, form) under the message. */
    public CodeSuDialog content(@Nullable View view) {
        this.contentView = view;
        return this;
    }

    public CodeSuDialog primary(String label, @Nullable Runnable action) {
        this.primaryLabel = label;
        this.primaryAction = action;
        this.primaryKeepsOpen = false;
        return this;
    }

    /** Primary action that keeps the dialog open (for forms with pending work). */
    public CodeSuDialog primaryPersistent(String label, @Nullable Runnable action) {
        this.primaryLabel = label;
        this.primaryAction = action;
        this.primaryKeepsOpen = true;
        return this;
    }

    public CodeSuDialog secondary(String label, @Nullable Runnable action) {
        this.secondaryLabel = label;
        this.secondaryAction = action;
        return this;
    }

    public CodeSuDialog danger(String label, @Nullable Runnable action) {
        this.dangerLabel = label;
        this.dangerAction = action;
        return this;
    }

    /**
     * Runs when the dialog is cancelled. Do not use inside a DialogFragment:
     * it replaces the listener that the fragment relies on to dismiss itself.
     */
    public CodeSuDialog onCancelAction(@Nullable Runnable action) {
        this.cancelAction = action;
        return this;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_codehub_card);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        TextView title = findViewById(R.id.dialog_title);
        TextView message = findViewById(R.id.dialog_message);
        ImageView icon = findViewById(R.id.dialog_icon);
        FrameLayout content = findViewById(R.id.dialog_content);

        if (titleText != null && !titleText.isEmpty()) {
            title.setText(titleText);
        } else {
            title.setVisibility(View.GONE);
        }

        if (messageText != null && !messageText.isEmpty()) {
            message.setText(messageText);
        } else {
            message.setVisibility(View.GONE);
        }

        if (iconDrawable != null) {
            icon.setImageDrawable(iconDrawable);
            icon.setVisibility(View.VISIBLE);
        } else if (iconRes != 0) {
            icon.setImageResource(iconRes);
            icon.setVisibility(View.VISIBLE);
        }

        if (contentView != null) {
            content.removeAllViews();
            content.addView(contentView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            content.setVisibility(View.VISIBLE);
        }

        bindAction(findViewById(R.id.dialog_primary), primaryLabel, primaryAction, primaryKeepsOpen);
        bindAction(findViewById(R.id.dialog_secondary), secondaryLabel, secondaryAction, false);
        bindAction(findViewById(R.id.dialog_danger), dangerLabel, dangerAction, false);

        if (cancelAction != null) {
            setOnCancelListener(dialog -> cancelAction.run());
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        // La ventana se dimensiona aqui: en onCreate el layout se descarta al mostrar.
        getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT);
    }

    private void bindAction(Button button, String label, @Nullable Runnable action, boolean keepOpen) {
        if (label == null || label.isEmpty()) {
            button.setVisibility(View.GONE);
            return;
        }
        button.setVisibility(View.VISIBLE);
        button.setText(label);
        button.setOnClickListener(v -> {
            if (!keepOpen) dismiss();
            if (action != null) action.run();
        });
    }

    /** Primary action button, for callers that need to enable or disable it. */
    public Button primaryButton() {
        return findViewById(R.id.dialog_primary);
    }

    /** Secondary action button, for callers that need to enable or disable it. */
    public Button secondaryButton() {
        return findViewById(R.id.dialog_secondary);
    }

    public void setPrimaryEnabled(boolean enabled) {
        Button button = primaryButton();
        if (button != null) button.setEnabled(enabled);
    }

    public void setSecondaryEnabled(boolean enabled) {
        Button button = secondaryButton();
        if (button != null) button.setEnabled(enabled);
    }
}
