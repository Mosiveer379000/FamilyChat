package com.familychat.app;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** কোড দিয়ে সাধারণ স্ক্রিন বানানোর ছোট সহায়ক */
final class UiKit {

    private UiKit() {
    }

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static TextView text(Context c, CharSequence t, float sp, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    static GradientDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static void ripple(View v) {
        TypedValue tv = new TypedValue();
        v.getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        v.setBackgroundResource(tv.resourceId);
    }

    /** ছবি + নাম + নিচে ছোট লেখা (+ ঐচ্ছিক টিক) */
    static LinearLayout accountRow(Context c, final String uid, String name, String sub, boolean check) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        ripple(r);

        ImageView av = new ImageView(c);
        r.addView(av, new LinearLayout.LayoutParams(dp(c, 56), dp(c, 56)));
        AvatarLoader.load(av, uid);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(dp(c, 16));
        r.addView(col, lp);

        String shown = name == null ? "" : name;
        if (shown.isEmpty()) {   // ফোনে রাখা নাম/ইউজারনেম আগে
            for (Supa.Acct a : Supa.accounts()) {
                if (a.uid.equals(uid)) shown = a.name.isEmpty() ? a.username : a.name;
            }
        }
        final TextView nameTv = text(c, shown, 19, 0xFFFFFFFF, false);
        col.addView(nameTv);
        if (shown.isEmpty()) {
            // প্রোফাইলে আসল নাম থাকলে সেটা; না থাকলে "User" না দেখিয়ে সাধারণ লেখা
            ProfileCache.get(uid, p -> nameTv.setText(
                    ProfileCache.FALLBACK_NAME.equals(p.name) ? "Family Chat account" : p.name));
        }
        if (sub != null && !sub.isEmpty()) col.addView(text(c, sub, 14, 0xFF8A8D91, false));

        if (check) r.addView(text(c, "\u2713", 26, 0xFFFFFFFF, false));
        return r;
    }
}
