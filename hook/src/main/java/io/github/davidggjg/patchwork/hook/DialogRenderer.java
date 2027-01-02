package io.github.davidggjg.patchwork.hook;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Draws a popup with framework views only. The manager shows its preview through this same class,
 * so what the author sees is what the patched app shows.
 */
public final class DialogRenderer {
    public interface Listener {
        /** The popup is gone. {@code never} is set when the reader asked not to see it again. */
        void onClosed(boolean never);
    }

    /** A popup on screen. */
    public static final class Handle {
        private final Dialog dialog;
        private boolean closed;

        Handle(Dialog dialog) {
            this.dialog = dialog;
        }

        /** Whether the popup really is on screen, and not only built. */
        public boolean isShowing() {
            return !closed && dialog.isShowing();
        }

        /** Takes the popup off the screen without telling the listener. */
        public void discard() {
            closed = true;
            dismissQuietly(dialog);
        }
    }

    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    private static final String BLOCKED_SCHEMES = ",,intent,javascript,file,content,data,";

    private final Activity activity;
    private final DialogSpec spec;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final boolean dark;
    private final boolean rtl;
    private final int surface;
    private final int onSurface;
    private final int onSurfaceSoft;
    private final int accent;

    private Dialog dialog;
    private Handle handle;
    private CheckBox neverAgain;

    private DialogRenderer(Activity activity, DialogSpec spec, Listener listener) {
        this.activity = activity;
        this.spec = spec;
        this.listener = listener;
        int night = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        dark = "dark".equals(spec.theme) || (!"light".equals(spec.theme) && night == Configuration.UI_MODE_NIGHT_YES);
        rtl = isRtl(spec.title + spec.message);
        surface = dark ? 0xFF1C2333 : 0xFFFFFFFF;
        onSurface = dark ? 0xFFEDF0F7 : 0xFF161C2B;
        onSurfaceSoft = dark ? 0xFFB3BCD0 : 0xFF4C566B;
        // A dark accent disappears on a dark card
        accent = dark && luminance(spec.accent) < 0.18 ? blend(spec.accent, 0xFFFFFFFF, 0.45f) : spec.accent;
    }

    /** @return the popup, or null for a toast, which cannot be taken back or answered. */
    public static Handle show(Activity activity, DialogSpec spec, Listener listener) {
        return new DialogRenderer(activity, spec, listener).show();
    }

    private Handle show() {
        if (!spec.html.isEmpty()) {
            try {
                return showPage();
            } catch (RuntimeException noWebView) {
                // Drawn from the rest of the settings then, which is better than nothing
                Log.w("Patchwork", "Cannot show the code of a popup", noWebView);
            }
        }
        if (DialogSpec.TYPE_TOAST.equals(spec.type)) {
            String text = spec.title.isEmpty() ? spec.message
                    : spec.message.isEmpty() ? spec.title : spec.title + "\n" + spec.message;
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
            handler.post(new Runnable() {
                @Override
                public void run() {
                    listener.onClosed(false);
                }
            });
            return null;
        }

        boolean banner = DialogSpec.TYPE_BANNER.equals(spec.type);
        boolean sheet = DialogSpec.TYPE_SHEET.equals(spec.type);

        dialog = new Dialog(activity);
        handle = new Handle(dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(frame(banner ? bannerCard() : dialogCard(sheet), sheet));

        // Without a button there would be no way out
        final boolean closable = spec.cancelable || spec.buttons.isEmpty();
        dialog.setCancelable(closable && spec.countdown == 0);
        dialog.setCanceledOnTouchOutside(closable && spec.countdown == 0);
        if (closable && spec.countdown > 0) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    dialog.setCancelable(true);
                    dialog.setCanceledOnTouchOutside(true);
                }
            }, spec.countdown * 1000L);
        }
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface ignored) {
                close(neverAgain != null && neverAgain.isChecked());
            }
        });

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.getDecorView().setPadding(0, 0, 0, 0);
            window.setLayout(MATCH, WRAP);
            window.setGravity(banner ? Gravity.TOP : sheet ? Gravity.BOTTOM : Gravity.CENTER);
            window.setWindowAnimations(sheet
                    ? android.R.style.Animation_InputMethod
                    : banner ? android.R.style.Animation_Toast : android.R.style.Animation_Dialog);
            if (banner) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                // The app underneath stays usable
                window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            } else {
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(0.6f);
            }
        }
        dialog.show();

        if (banner) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    dismissQuietly(dialog);
                }
            }, spec.duration * 1000L);
        }
        return handle;
    }

    private Handle showPage() {
        final WebView page = CodePage.create(activity, spec.html, handler, new CodePage.Host() {
            @Override
            public void act(String action, String value) {
                if (handle == null || handle.closed) return;
                perform(action, value);
                // Opening a link or copying a text may be one of many things the popup offers
                if ("dismiss".equals(action) || "never".equals(action) || "exit".equals(action)) finish("never".equals(action));
            }

            @Override
            public void broken() {
                if (handle != null && !handle.closed) finish(false);
            }

            @Override
            public boolean isDark() {
                return dark;
            }

            @Override
            public InputStream image() {
                try {
                    return spec.image.isEmpty() ? null : open(spec.image);
                } catch (Exception gone) {
                    return null;
                }
            }
        });

        dialog = new Dialog(activity);
        handle = new Handle(dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(page, new ViewGroup.LayoutParams(MATCH, MATCH));
        // A page that never closes itself needs another way out
        dialog.setCancelable(spec.cancelable || !spec.html.contains("Popup."));
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface ignored) {
                page.destroy();
                close(false);
            }
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.getDecorView().setPadding(0, 0, 0, 0);
            window.setLayout(MATCH, MATCH);
            window.setWindowAnimations(android.R.style.Animation_Dialog);
            // How dark it gets behind the popup is up to the page as well
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
        return handle;
    }

    private void finish(boolean never) {
        handler.removeCallbacksAndMessages(null);
        if (handle.closed) return;
        handle.closed = true;
        dismissQuietly(dialog);
        listener.onClosed(never);
    }

    private void close(boolean never) {
        handler.removeCallbacksAndMessages(null);
        if (handle.closed) return;
        handle.closed = true;
        listener.onClosed(never);
    }

    private View frame(View card, boolean sheet) {
        FrameLayout frame = new FrameLayout(activity);
        int side = sheet ? 0 : dp(20);
        frame.setPadding(side, sheet ? 0 : dp(24), side, sheet ? 0 : dp(24));
        int available = activity.getResources().getDisplayMetrics().widthPixels - 2 * side;
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(Math.min(available, dp(sheet ? 560 : 400)), WRAP);
        params.gravity = Gravity.CENTER;
        frame.addView(card, params);
        return frame;
    }

    private LinearLayout card(float topRadius, float bottomRadius) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        GradientDrawable background = new GradientDrawable();
        background.setColor(surface);
        float top = dp(topRadius);
        float bottom = dp(bottomRadius);
        background.setCornerRadii(new float[]{top, top, top, top, bottom, bottom, bottom, bottom});
        card.setBackground(background);
        if (topRadius == bottomRadius) card.setClipToOutline(true);
        return card;
    }

    private View dialogCard(boolean sheet) {
        LinearLayout card = card(28, sheet ? 0 : 28);
        Bitmap image = loadImage(spec.imageIsCover ? 1080 : 256);

        if (image != null && spec.imageIsCover) {
            ImageView cover = new ImageView(activity);
            cover.setImageBitmap(image);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(cover, new LinearLayout.LayoutParams(MATCH, dp(168)));
        }

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24), dp(24), dp(24), dp(sheet ? 32 : 20));
        card.addView(body, new LinearLayout.LayoutParams(MATCH, WRAP));

        if (image != null && !spec.imageIsCover) {
            ImageView icon = new ImageView(activity);
            icon.setImageBitmap(image);
            icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable mask = new GradientDrawable();
            mask.setCornerRadius(dp(16));
            mask.setColor(Color.TRANSPARENT);
            icon.setBackground(mask);
            icon.setClipToOutline(true);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(60), dp(60));
            params.bottomMargin = dp(16);
            body.addView(icon, params);
        }

        if (!spec.title.isEmpty()) {
            TextView title = text(spec.title, 21, onSurface);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            body.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        if (!spec.message.isEmpty()) {
            TextView message = text(spec.message, 15.5f, onSurfaceSoft);
            message.setLineSpacing(0, 1.25f);
            message.setAutoLinkMask(Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES);
            message.setText(spec.message);
            message.setLinkTextColor(accent);
            message.setMovementMethod(LinkMovementMethod.getInstance());
            // Long messages scroll and leave the buttons on screen
            final int limit = activity.getResources().getDisplayMetrics().heightPixels * 2 / 5;
            ScrollView scroll = new ScrollView(activity) {
                @Override
                protected void onMeasure(int width, int height) {
                    super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
                }
            };
            scroll.setVerticalFadingEdgeEnabled(true);
            scroll.addView(message, new ViewGroup.LayoutParams(MATCH, WRAP));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
            params.topMargin = spec.title.isEmpty() ? 0 : dp(10);
            body.addView(scroll, params);
        }

        if (spec.neverAgainOption) {
            neverAgain = new CheckBox(activity);
            neverAgain.setText(spec.neverAgainText);
            neverAgain.setTextColor(onSurfaceSoft);
            neverAgain.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            neverAgain.setButtonTintList(ColorStateList.valueOf(accent));
            neverAgain.setMinHeight(dp(48));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
            params.topMargin = dp(8);
            body.addView(neverAgain, params);
        }

        addButtons(body);
        return card;
    }

    private void addButtons(LinearLayout body) {
        if (spec.buttons.isEmpty()) return;
        boolean sideBySide = spec.buttons.size() == 2
                && spec.buttons.get(0).text.length() <= 14 && spec.buttons.get(1).text.length() <= 14;
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(sideBySide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(MATCH, WRAP);
        rowParams.topMargin = dp(20);
        body.addView(row, rowParams);

        final List<TextView> views = new ArrayList<TextView>();
        for (int i = 0; i < spec.buttons.size(); i++) {
            TextView view = button(spec.buttons.get(i), i == 0);
            LinearLayout.LayoutParams params = sideBySide
                    ? new LinearLayout.LayoutParams(0, dp(48), 1)
                    : new LinearLayout.LayoutParams(MATCH, dp(48));
            if (i > 0) {
                if (sideBySide) params.setMarginStart(dp(8));
                else params.topMargin = dp(8);
            }
            row.addView(view, params);
            views.add(view);
        }
        if (spec.countdown > 0) countDown(views, spec.countdown);
    }

    private void countDown(final List<TextView> views, final int seconds) {
        for (int i = 0; i < views.size(); i++) {
            String label = spec.buttons.get(i).text;
            views.get(i).setEnabled(seconds == 0);
            views.get(i).setAlpha(seconds == 0 ? 1f : 0.5f);
            views.get(i).setText(seconds == 0 ? label : String.format(Locale.ROOT, "%s (%d)", label, seconds));
        }
        if (seconds == 0) return;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                countDown(views, seconds - 1);
            }
        }, 1000);
    }

    private TextView button(final DialogSpec.Button button, boolean primary) {
        int textColor = primary ? (luminance(accent) > 0.45 ? 0xFF161C2B : 0xFFFFFFFF) : accent;
        TextView view = text(button.text, 15, textColor);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(14));
        shape.setColor(primary ? accent : blend(surface, accent, dark ? 0.16f : 0.09f));
        Drawable ripple = new RippleDrawable(ColorStateList.valueOf(textColor & 0x33FFFFFF), shape, null);
        view.setBackground(ripple);
        view.setClickable(true);
        view.setFocusable(true);
        view.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                boolean never = "never".equals(button.action) || (neverAgain != null && neverAgain.isChecked());
                perform(button.action, button.value);
                finish(never);
            }
        });
        return view;
    }

    private View bannerCard() {
        LinearLayout card = card(20, 20);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setElevation(dp(8));

        Bitmap image = loadImage(192);
        if (image != null) {
            ImageView icon = new ImageView(activity);
            icon.setImageBitmap(image);
            icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(40), dp(40));
            params.setMarginEnd(dp(12));
            card.addView(icon, params);
        }

        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        if (!spec.title.isEmpty()) {
            TextView title = text(spec.title, 15.5f, onSurface);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            texts.addView(title);
        }
        if (!spec.message.isEmpty()) {
            TextView message = text(spec.message, 14, onSurfaceSoft);
            message.setMaxLines(4);
            message.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(message);
        }
        card.addView(texts, new LinearLayout.LayoutParams(0, WRAP, 1));

        final DialogSpec.Button button = spec.buttons.isEmpty() ? null : spec.buttons.get(0);
        if (button != null) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(WRAP, dp(40));
            params.setMarginStart(dp(12));
            card.addView(button(button, true), params);
        }
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                dismissQuietly(dialog);
            }
        });
        return card;
    }

    private TextView text(String value, float size, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextDirection(rtl ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
        view.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        return view;
    }

    private void perform(String action, String value) {
        try {
            if ("url".equals(action)) {
                Uri uri = Uri.parse(value.contains(":") ? value : "https://" + value);
                if (isOpenable(uri)) activity.startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } else if ("copy".equals(action)) {
                ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText(spec.title, value));
            } else if ("share".equals(action)) {
                Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value);
                activity.startActivity(Intent.createChooser(send, null));
            } else if ("exit".equals(action)) {
                activity.finishAffinity();
            }
        } catch (RuntimeException nothingOpensIt) {
            Toast.makeText(activity, value, Toast.LENGTH_LONG).show();
        }
    }

    /** Refuses schemes that reach into the app itself, or start anything at all, rather than open a page. */
    private static boolean isOpenable(Uri uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        return !BLOCKED_SCHEMES.contains("," + scheme + ",");
    }

    private Bitmap loadImage(int target) {
        if (spec.image.isEmpty()) return null;
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            InputStream bounds = open(spec.image);
            BitmapFactory.decodeStream(bounds, null, options);
            bounds.close();
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / (options.inSampleSize * 2) >= target) {
                options.inSampleSize *= 2;
            }
            InputStream input = open(spec.image);
            Bitmap bitmap = BitmapFactory.decodeStream(input, null, options);
            input.close();
            return bitmap;
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    // The preview of the manager reads a file, a patched app its own assets
    private InputStream open(String path) throws Exception {
        return path.startsWith("/") ? new FileInputStream(path) : activity.getAssets().open(path);
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static void dismissQuietly(Dialog dialog) {
        try {
            if (dialog.isShowing()) dialog.dismiss();
        } catch (IllegalArgumentException alreadyGone) {
            // Its screen was closed first
        }
    }

    static boolean isRtl(String text) {
        for (int i = 0; i < text.length(); i++) {
            byte direction = Character.getDirectionality(text.charAt(i));
            if (direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                    || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true;
            if (direction == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return false;
        }
        return false;
    }

    private static double luminance(int color) {
        return (0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color)) / 255;
    }

    private static int blend(int from, int to, float share) {
        return Color.rgb(
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * share),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * share),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * share));
    }
}
