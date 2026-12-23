package com.smarternow.bulkmessaging.util;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Stores the most recent fatal application crash for review and email
 * the next time the application starts.
 */
public final class CrashReportManager {
    private static final String REPORT_FILE = "pending-crash-report.txt";
    private static final int MAX_STACK_TRACE_CHARS = 24000;
    private static final Pattern SECRET_VALUE = Pattern.compile(
            "(?i)(api[_-]?key|access[_-]?token|refresh[_-]?token|password|secret)(\\\\s*[:=]\\\\s*)[^\\\\s,;]+");

    private CrashReportManager() {}

    public static void install(Context context) {
        final Context appContext = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();

        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                saveReport(appContext, thread, throwable);
            } catch (Throwable ignored) {
                // Crash reporting must never prevent Android's normal crash handling.
            }

            if (previous != null) {
                previous.uncaughtException(thread, throwable);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }

    private static void saveReport(Context context, Thread thread, Throwable throwable)
            throws Exception {
        StringWriter stackWriter = new StringWriter();
        throwable.printStackTrace(new PrintWriter(stackWriter));
        String stack = stackWriter.toString();
        if (stack.length() > MAX_STACK_TRACE_CHARS) {
            stack = stack.substring(0, MAX_STACK_TRACE_CHARS) + "\\n[stack trace truncated]";
        }
        stack = SECRET_VALUE.matcher(stack).replaceAll("$1$2[REDACTED]");

        String version = "unknown";
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            if (info.versionName != null) version = info.versionName;
        } catch (Exception ignored) {}

        String report = "Smarternow Bulk Messaging crash report\\n"
                + "Time: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
                    .format(new Date()) + "\\n"
                + "App version: " + version + "\\n"
                + "Android: " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\\n"
                + "Device: " + Build.MANUFACTURER + " " + Build.MODEL + "\\n"
                + "Process: " + context.getPackageName() + "\\n"
                + "Thread: " + (thread == null ? "unknown" : thread.getName()) + "\\n\\n"
                + stack;

        File destination = new File(context.getFilesDir(), REPORT_FILE);
        File temporary = new File(context.getFilesDir(), REPORT_FILE + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(report.getBytes("UTF-8"));
            output.getFD().sync();
        }
        if (!temporary.renameTo(destination)) {
            try (FileOutputStream output = new FileOutputStream(destination)) {
                output.write(report.getBytes("UTF-8"));
                output.getFD().sync();
            }
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
        }
    }

    public static String readPendingReport(Context context) {
        File file = new File(context.getFilesDir(), REPORT_FILE);
        if (!file.isFile()) return null;
        try {
            byte[] bytes = new byte[(int) Math.min(file.length(), MAX_STACK_TRACE_CHARS + 2000)];
            try (java.io.FileInputStream input = new java.io.FileInputStream(file)) {
                int count = input.read(bytes);
                if (count <= 0) return null;
                return new String(bytes, 0, count, "UTF-8");
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void clearPendingReport(Context context) {
        File file = new File(context.getFilesDir(), REPORT_FILE);
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
