package com.codehub.app.codesu.ui.guide;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.codehub.app.codesu.R;

/** Confirmation shown when CodeService finished the guided setup. */
public class CodeServiceSuccessDialog extends Dialog {

    private final String message;
    private final String details;
    private final Runnable onContinue;

    public CodeServiceSuccessDialog(@NonNull Context context, String message, String details,
                                    Runnable onContinue) {
        super(context);
        this.message = message;
        this.details = details;
        this.onContinue = onContinue;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_code_service_success);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT);
        setCancelable(true);

        TextView messageView = findViewById(R.id.success_message);
        TextView detailsView = findViewById(R.id.success_details);
        if (message != null && !message.isEmpty()) messageView.setText(message);
        if (details != null && !details.isEmpty()) detailsView.setText(details);

        Button action = findViewById(R.id.success_action);
        action.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
                if (onContinue != null) onContinue.run();
            }
        });
    }
}
