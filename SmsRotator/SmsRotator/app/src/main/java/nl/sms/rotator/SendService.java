package nl.sms.rotator;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.telephony.SmsManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class SendService extends Service {

    public static final String ACTION_START = "nl.sms.rotator.START";
    public static final String ACTION_STOP = "nl.sms.rotator.STOP";
    private static final String ACTION_SENT = "nl.sms.rotator.SENT";
    private static final String CHANNEL = "sms_send";
    private static final int NOTIF_ID = 1;
    private static final int NOTIF_DONE_ID = 2;

    private static final int MAX_PER_TEXT = 85;
    private final Map<Integer, Integer> textHits = new HashMap<>();
    private final Set<String> sentBodies = new HashSet<>();

    public static volatile boolean running;
    public static volatile int pos, ok, fail, total;
    public static volatile String last = "";
    public static volatile String state = "";
    public static final StringBuffer failed = new StringBuffer();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String[]> queue = new ArrayList<>();
    private final List<String> msgs = new ArrayList<>();
    private final List<Boolean> useCode = new ArrayList<>();
    private long delayMs = 2000;
    private int mode;
    private int reqCounter;
    private PowerManager.WakeLock wakeLock;
    private NotificationManager nm;
    private SharedPreferences prefs;

    private String NUM = "+33651540571";
    private String NAME = "papa";
    private String APP = "WhatsApp";
    private final Map<String, String[]> risky = new HashMap<>();

    private static final String[] OPEN = {
            "Coucou", "Salut", "Hey", "Coucou", "Salut", "Coucou", "Coucou", "Salut"
    };
    private static final String[] STATE = {
            "mon portable ne marche plus", "mon tel est HS", "mon gsm est casse",
            "mon portable est mort", "mon vieux tel est foutu", "mon tel a lache",
            "mon gsm ne marche plus du tout", "mon portable est naze",
            "mon gsm a rendu l'ame", "mon tel bug complet",
            "le tel est casse", "mon portable est foutu"
    };
    private static final String[] NEWNUM = {
            "Prends ca", "Note ca", "Mon nouveau contact", "Mon nouveau, garde-le",
            "Garde ca", "Celui-ci, c'est le mien", "Prends le mien",
            "Garde celui-la", "Note le mien", "Mon nouveau, c'est celui-ci",
            "Prends mon nouveau contact", "C'est bien le mien"
    };
    private static final String[] CLOSE = {
            "Envoie-moi un message sur WhatsApp stp", "Ecris-moi sur WhatsApp",
            "Reponds-moi sur WhatsApp", "Contacte-moi sur WhatsApp",
            "Passe par WhatsApp stp", "Ecris-moi sur WhatsApp stp",
            "Envoie-moi un WhatsApp stp", "Contacte-moi par WhatsApp"
    };

    private static final Map<String, String[]> SYN = new HashMap<>();
    static {
        SYN.put("nouveau", new String[]{"autre", "recent", "different"});
        SYN.put("nouvelle", new String[]{"autre", "recente", "differente"});
        SYN.put("numero", new String[]{"contact", "ligne", "tel"});
        SYN.put("telephone", new String[]{"portable", "gsm", "tel"});
        SYN.put("gratis", new String[]{"free", "zonder kosten", "kosteloos"});
        SYN.put("promo", new String[]{"actie", "aanbieding", "korting"});
        SYN.put("cliquez", new String[]{"tik", "klik"});
        SYN.put("lien", new String[]{"link", "url"});
        SYN.put("urgent", new String[]{"dringend", "spoed"});
        SYN.put("important", new String[]{"belangrijk", "cruciaal"});
        SYN.put("offre", new String[]{"aanbod", "voorstel"});
        SYN.put("sms", new String[]{"berichtje", "texto"});
        SYN.put("whatsapp", new String[]{"Whatsapp", "Whats App", "wa"});
    }

    private final java.util.Random rnd = new java.util.Random();

    private final BroadcastReceiver sentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (getResultCode() == Activity.RESULT_OK) {
                ok++;
            } else {
                fail++;
                failed.append(i.getStringExtra("to")).append("\n");
            }
            if (running) updateNotification();
        }
    };

    private final Runnable sendNext = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (pos >= total) {
                finish("Klaar");
                return;
            }
            int ni, mi;
            if (mode == 1) {
                ni = pos / msgs.size();
                mi = pos % msgs.size();
            } else if (mode == 2) {
                ni = pos % queue.size();
                mi = pos / queue.size();
            } else {
                ni = pos;
                mi = pos % msgs.size();
            }
            String[] r = queue.get(ni);

            String body = fill("");
            int tries = 0;
            while ((body.length() > 160 || sentBodies.contains(body)) && tries++ < 30) {
                body = fill("");
            }
            sentBodies.add(body);
            String text = body;
            if (useCode.get(mi)) {
                text = randomCode() + "\n" + text;
            }

            int hit = textHits.containsKey(mi) ? textHits.get(mi) + 1 : 1;
            textHits.put(mi, hit);

            try {
                SmsManager sm = Build.VERSION.SDK_INT >= 31
                        ? getSystemService(SmsManager.class)
                        : SmsManager.getDefault();
                ArrayList<String> parts = sm.divideMessage(text);
                ArrayList<PendingIntent> sentIntents = new ArrayList<>();
                for (int k = 0; k < parts.size(); k++) {
                    if (k < parts.size() - 1) {
                        sentIntents.add(null);
                    } else {
                        Intent in = new Intent(ACTION_SENT).setPackage(getPackageName());
                        in.putExtra("to", r[0]);
                        sentIntents.add(PendingIntent.getBroadcast(SendService.this,
                                reqCounter++, in,
                                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
                    }
                }
                sm.sendMultipartTextMessage(r[0], null, parts, sentIntents, null);
            } catch (Exception ex) {
                fail++;
                failed.append(r[0]).append(" (").append(ex.getMessage()).append(")\n");
            }

            String warn = "";
            if (hit == MAX_PER_TEXT) {
                warn = " · LET OP: tekst " + (mi + 1) + " op " + MAX_PER_TEXT + ", wissel van SIM";
            } else if (hit > MAX_PER_TEXT) {
                warn = " · tekst " + (mi + 1) + " >" + MAX_PER_TEXT;
            }

            last = (ni + 1) + ": " + r[0]
                    + (mode != 0 ? " (tekst " + (mi + 1) + "/" + msgs.size() + ")" : "")
                    + warn;
            pos++;
            prefs.edit().putInt("resume_pos", pos).apply();
            updateNotification();
            if (pos >= total) {
                finish("Klaar");
            } else {
                handler.postDelayed(this, delayMs);
            }
        }
    };

    private String fill(String unused) {
        String name = NAME.isEmpty() ? "" : (" " + NAME);
        String app = APP.isEmpty() ? "SMS" : APP;
        List<String> parts = new ArrayList<>();
        if (rnd.nextBoolean()) {
            parts.add(NUM + ".");
            parts.add(pick(OPEN) + name + ".");
            String s = pick(STATE);
            parts.add(s.substring(0, 1).toUpperCase() + s.substring(1) + ".");
            parts.add(pick(NEWNUM) + ".");
            parts.add(pick(CLOSE).replace("WhatsApp", app) + ".");
        } else {
            parts.add(pick(OPEN) + name + ".");
            String s = pick(STATE);
            parts.add(s.substring(0, 1).toUpperCase() + s.substring(1) + ".");
            parts.add(pick(NEWNUM) + ": " + NUM + ".");
            parts.add(pick(CLOSE).replace("WhatsApp", app) + ".");
        }
        return applyRisky(String.join(" ", parts));
    }

    private String applyRisky(String t) {
        if (risky.isEmpty()) return t;
        String out = t;
        for (Map.Entry<String, String[]> e : risky.entrySet()) {
            String[] syns = e.getValue();
            if (syns.length == 0) continue;
            out = out.replaceAll("(?i)\\b" + java.util.regex.Pattern.quote(e.getKey()) + "\\b",
                    syns[rnd.nextInt(syns.length)]);
        }
        return out;
    }

    private String pick(String[] a) {
        return a[rnd.nextInt(a.length)];
    }

    private final Runnable shutdown = new Runnable() {
        @Override
        public void run() {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            nm.notify(NOTIF_DONE_ID, buildNotification(
                    state + " — verstuurd " + pos + "/" + total
                            + ", bevestigd " + ok + ", mislukt " + fail, false));
            stopSelf();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        prefs = getSharedPreferences("sms", MODE_PRIVATE);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Sms versturen", NotificationManager.IMPORTANCE_LOW));
        IntentFilter f = new IntentFilter(ACTION_SENT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(sentReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(sentReceiver, f);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();

        if (ACTION_STOP.equals(action)) {
            if (running) finish("Gestopt");
            else stopSelf();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification n = buildNotification("Starten...", true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }

        if (running) return START_NOT_STICKY;
        handler.removeCallbacks(shutdown);
        nm.cancel(NOTIF_DONE_ID);

        loadData();
        if (queue.isEmpty() || msgs.isEmpty()) {
            state = "Geen nummers of teksten";
            running = false;
            handler.post(shutdown);
            return START_NOT_STICKY;
        }

        total = mode == 0 ? queue.size() : queue.size() * msgs.size();
        pos = Math.max(0, Math.min(total, intent.getIntExtra("start", 0)));
        ok = 0;
        fail = 0;
        failed.setLength(0);
        last = "";
        state = "";
        textHits.clear();
        sentBodies.clear();
        running = true;

        PowerManager pm = getSystemService(PowerManager.class);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "smsrotator:send");
        wakeLock.acquire(6 * 60 * 60 * 1000L);

        updateNotification();
        handler.post(sendNext);
        return START_NOT_STICKY;
    }

    private static final String CODE_CHARS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int CODE_LENGTH = 5;

    private String randomCode() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(CODE_CHARS.charAt(rnd.nextInt(CODE_CHARS.length())));
        }
        return sb.toString();
    }

    private void loadData() {
        NUM = prefs.getString("cfg_num", "+33651540571");
        if (NUM.isEmpty()) NUM = "+33651540571";
        NAME = prefs.getString("cfg_name", "papa");
        APP = prefs.getString("cfg_app", "WhatsApp");
        if (APP.isEmpty()) APP = "SMS";

        risky.clear();
        for (String w : prefs.getString("cfg_risky", "").split("[,;\\r\\n]")) {
            String k = w.trim().toLowerCase();
            if (k.isEmpty()) continue;
            String[] s = SYN.get(k);
            if (s != null) risky.put(k, s);
        }

        queue.clear();
        msgs.clear();
        useCode.clear();
        for (String line : prefs.getString("numbers", "").split("\\r?\\n")) {
            if (line.trim().isEmpty()) continue;
            String[] p = line.split(",", 2);
            queue.add(new String[]{p[0].trim(), p.length > 1 ? p[1].trim() : ""});
        }
        int n = prefs.getInt("msgcount", 0);
        for (int i = 0; i < n; i++) {
            String t = prefs.getString("msg" + i, "").trim();
            if (!t.isEmpty() && prefs.getBoolean("act" + i, false)) {
                msgs.add(t);
                useCode.add(prefs.getBoolean("code" + i, false));
            }
        }
        if (msgs.isEmpty()) {
            msgs.add("x");
            useCode.add(false);
        }
        mode = Math.max(0, Math.min(2,
                prefs.getInt("mode", prefs.getBoolean("pernumber", false) ? 1 : 0)));
        long ms = 2000;
        try {
            ms = Long.parseLong(prefs.getString("delay", "2000").trim());
        } catch (Exception ignored) { }
        delayMs = Math.max(100, ms);
    }

    private void finish(String why) {
        running = false;
        state = why;
        handler.removeCallbacks(sendNext);
        if ("Klaar".equals(why)) prefs.edit().remove("resume_pos").apply();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        handler.removeCallbacks(shutdown);
        handler.postDelayed(shutdown, 5000);
    }

    private void updateNotification() {
        nm.notify(NOTIF_ID, buildNotification(
                "Verstuurd " + pos + "/" + total + " · " + last, true));
    }

    private Notification buildNotification(String text, boolean ongoing) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("SMS Rotator")
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setContentIntent(openPi);

        if (ongoing) {
            b.setProgress(Math.max(total, 1), pos, total == 0);
            Intent stop = new Intent(this, SendService.class).setAction(ACTION_STOP);
            PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "Stop", stopPi).build());
            if (Build.VERSION.SDK_INT >= 31) {
                b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
            }
        }
        return b.build();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(sentReceiver);
        } catch (Exception ignored) { }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        running = false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
