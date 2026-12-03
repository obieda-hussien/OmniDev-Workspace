package com.omnidev.workspace.data.tools;

final class DriveMutationPolicy {
    private DriveMutationPolicy() {}

    static String grant(String action) {
        if ("create_folder".equals(action) || "rename".equals(action)) return "write";
        if ("trash".equals(action)) return "trash";
        if ("restore".equals(action)) return "restore";
        if ("share".equals(action)) return "share";
        return null;
    }

    static boolean share(String role, String recipient) {
        return ("reader".equals(role) || "writer".equals(role))
            && recipient != null && recipient.length() <= 254
            && recipient.matches("[A-Za-z0-9_+%-]+(?:\\.[A-Za-z0-9_+%-]+)*@(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63}");
    }

    static boolean title(String title) {
        if (title == null || title.trim().isEmpty() || title.length() > 200) return false;
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            int type = Character.getType(c);
            if (Character.isISOControl(c) || type == Character.FORMAT ||
                type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR) return false;
        }
        return true;
    }
}
