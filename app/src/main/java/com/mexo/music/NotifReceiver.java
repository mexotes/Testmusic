package com.mexo.music;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/* v6 - Notification ke buttons (prev / play-pause / next) yahan aate hain.
   MainActivity apne aap ko listener bana leti hai; app band ho to
   tap ka koi asar nahi (player bhi app ke saath band hota hai). */
public class NotifReceiver extends BroadcastReceiver {

    public interface Listener {
        void onToggle();
        void onNext();
        void onPrev();
    }

    public static volatile Listener listener;

    @Override
    public void onReceive(Context context, Intent intent) {
        Listener l = listener;
        if (l == null || intent == null || intent.getAction() == null) return;
        switch (intent.getAction()) {
            case MusicService.ACTION_TOGGLE: l.onToggle(); break;
            case MusicService.ACTION_NEXT: l.onNext(); break;
            case MusicService.ACTION_PREV: l.onPrev(); break;
        }
    }
}
