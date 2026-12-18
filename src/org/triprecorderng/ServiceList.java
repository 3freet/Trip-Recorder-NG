package org.triprecorderng;

/**
 * The colon-separated list Android keeps in "enabled_accessibility_services". Other apps' entries are left exactly as
 * they are written. Pure logic (no Android types), so it can be checked with a plain javac/java run.
 */
final class ServiceList {
    private ServiceList() {}

    /** Whether the list names this service, in the long or the short form of the class name. */
    static boolean contains(String list, String pkg, String cls) {
        for (String entry : list.split(":")) {
            if (names(entry, pkg, cls)) return true;
        }
        return false;
    }

    /** The list with this service named once, at the end. */
    static String with(String list, String pkg, String cls) {
        String rest = without(list, pkg, cls);
        boolean inPackage = cls.startsWith(pkg + ".");
        String ours = pkg + "/" + (inPackage ? cls.substring(pkg.length()) : cls);
        return rest.isEmpty() ? ours : rest + ":" + ours;
    }

    /** The list without this service, the other entries in their order. */
    static String without(String list, String pkg, String cls) {
        StringBuilder out = new StringBuilder();
        for (String entry : list.split(":")) {
            if (entry.isEmpty() || names(entry, pkg, cls)) continue;
            if (out.length() > 0) out.append(':');
            out.append(entry);
        }
        return out.toString();
    }

    /** As Android reads an entry (ComponentName.unflattenFromString): "pkg/.Name" means "pkg/pkg.Name". */
    private static boolean names(String entry, String pkg, String cls) {
        int slash = entry.indexOf('/');
        if (slash < 0 || slash + 1 >= entry.length()) return false;
        String p = entry.substring(0, slash);
        String c = entry.substring(slash + 1);
        if (c.startsWith(".")) c = p + c;
        return p.equals(pkg) && c.equals(cls);
    }
}
