package com.codehub.app.codesu.ui.cache;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.codehub.app.codesu.R;
import com.codehub.app.codesu.model.CacheAppInfo;
import com.codehub.app.codesu.util.CacheCleaner;

final class CacheAppAdapter extends RecyclerView.Adapter<CacheAppAdapter.Holder> {
    private final List<CacheAppInfo> apps = new ArrayList<>();
    private final Map<String, LiveResult> liveResults = new HashMap<>();
    /** Marcadores sintéticos cacheados por paquete (no recrear bitmap en cada scroll). */
    private final Map<String, Drawable> placeholderCache = new HashMap<>();

    void submit(List<CacheAppInfo> updated) {
        apps.clear();
        apps.addAll(updated);
        liveResults.clear();
        placeholderCache.clear();
        notifyDataSetChanged();
    }

    List<CacheAppInfo> getApps() { return new ArrayList<>(apps); }

    /** Resultado real de una app mientras corre el tasker (lista "live"). */
    void setLiveResult(String packageName, String status, long afterBytes) {
        LiveResult previous = liveResults.get(packageName);
        if (previous != null && previous.status.equals(status) && previous.afterBytes == afterBytes) return;
        liveResults.put(packageName, new LiveResult(status, afterBytes));
        for (int i = 0; i < apps.size(); i++) {
            if (packageName.equals(apps.get(i).packageName)) {
                notifyItemChanged(i);
                return;
            }
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View row = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.codesu_cache_item, parent, false);
        return new Holder(row);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        CacheAppInfo app = apps.get(position);
        Drawable icon = app.icon;
        if (icon == null) icon = placeholderFor(app, holder.itemView.getContext());
        holder.icon.setImageDrawable(icon);
        holder.name.setText(app.label);
        holder.packageName.setText((app.protectedApp ? "Protegida · " : app.systemApp ? "Sistema · " : "App · ")
                + app.packageName);
        boolean recommended = CacheCleaner.isDeepCleanCandidate(app);
        holder.advice.setText(recommended ? "Recomendable · limpieza segura" : app.protectedApp
                || CacheCleaner.isProtected(app.packageName) ? "No recomendable · app protegida"
                : app.systemApp && android.os.Build.VERSION.SDK_INT >= 36
                ? "Protegida · sistema Android 16"
                : "No recomendable · menos de 1 MB");
        holder.advice.setTextColor(ContextCompat.getColor(holder.itemView.getContext(),
                recommended ? R.color.codesu_badge_recommended : R.color.codesu_badge_removed));
        holder.itemView.setAlpha(app.protectedApp ? 0.72f : 1f);
        holder.size.setText(formatBytes(app.cacheBytes));
        LiveResult live = liveResults.get(app.packageName);
        if (live == null) return;
        if ("cleared".equals(live.status)) {
            holder.advice.setText("Limpia · caché borrada");
            holder.advice.setTextColor(ContextCompat.getColor(holder.itemView.getContext(),
                    R.color.codesu_badge_recommended));
            holder.size.setText(live.afterBytes >= 0L ? formatBytes(live.afterBytes)
                    : formatBytes(app.cacheBytes));
        } else if ("skipped".equals(live.status)) {
            holder.advice.setText("Omitida · sin caché suficiente");
            holder.advice.setTextColor(ContextCompat.getColor(holder.itemView.getContext(),
                    R.color.codesu_text_muted));
        } else if ("failed".equals(live.status)) {
            holder.advice.setText("Fallida · la app no respondió");
            holder.advice.setTextColor(ContextCompat.getColor(holder.itemView.getContext(),
                    R.color.codesu_badge_removed));
        }
    }

    @Override
    public int getItemCount() { return apps.size(); }

    /**
     * Icono sintético para las apps cuyo icono real no se cargó.
     *
     * Antes se cargaba el icono de TODAS las apps instaladas: en equipos con
     * muchas apps eso era la causa del lag al abrir la lista. Ahora solo se
     * cargan los iconos reales de las candidatas con más caché y el resto usa
     * esta marca sintética (letra inicial sobre fondo redondeado).
     */
    private Drawable placeholderFor(CacheAppInfo app, Context context) {
        Drawable cached = placeholderCache.get(app.packageName);
        if (cached != null) return cached;
        float density = context.getResources().getDisplayMetrics().density;
        int size = Math.max(24, Math.round(42 * density));
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int hue = Math.abs(app.packageName == null ? 0 : app.packageName.hashCode()) % 360;
        paint.setColor(Color.HSVToColor(new float[]{hue, 0.45f, 0.45f}));
        canvas.drawRoundRect(0f, 0f, size, size, size * 0.28f, size * 0.28f, paint);
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(size * 0.48f);
        String label = app.label == null ? "" : app.label.trim();
        String letter = label.isEmpty() ? "?" : label.substring(0, 1).toUpperCase(Locale.ROOT);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        canvas.drawText(letter, size / 2f, size / 2f - (metrics.ascent + metrics.descent) / 2f, paint);
        Drawable result = new BitmapDrawable(context.getResources(), bitmap);
        placeholderCache.put(app.packageName, result);
        return result;
    }

    static String formatBytes(long bytes) {
        if (bytes < 1024L) return "<1 KB";
        if (bytes < 1024L * 1024L) return String.format(java.util.Locale.getDefault(), "%.0f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(java.util.Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private static final class LiveResult {
        final String status;
        final long afterBytes;

        LiveResult(String status, long afterBytes) {
            this.status = status;
            this.afterBytes = afterBytes;
        }
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name;
        final TextView packageName;
        final TextView advice;
        final TextView size;

        Holder(@NonNull View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.codesu_cache_app_icon);
            name = itemView.findViewById(R.id.codesu_cache_app_name);
            packageName = itemView.findViewById(R.id.codesu_cache_app_package);
            advice = itemView.findViewById(R.id.codesu_cache_app_advice);
            size = itemView.findViewById(R.id.codesu_cache_app_size);
        }
    }
}
