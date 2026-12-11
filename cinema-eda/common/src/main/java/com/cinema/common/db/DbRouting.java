package com.cinema.common.db;

import java.util.function.Supplier;

/**
 * Управление маршрутизацией чтений:
 *  - по умолчанию транзакции @Transactional(readOnly = true) идут на реплику;
 *  - onPrimary(...) принудительно читает с primary (read-your-writes: пользователь
 *    только что сделал запись, а реплика могла ещё не догнать primary).
 * lastTarget() - куда реально ушёл последний запрос в этом потоке (для заголовка X-Read-From).
 */
public final class DbRouting {

    public static final String PRIMARY = "primary";
    public static final String REPLICA = "replica";

    private static final ThreadLocal<Boolean> FORCE_PRIMARY = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<String> LAST_TARGET = new ThreadLocal<>();

    private DbRouting() {
    }

    public static <T> T onPrimary(Supplier<T> action) {
        boolean previous = FORCE_PRIMARY.get();
        FORCE_PRIMARY.set(true);
        try {
            return action.get();
        } finally {
            FORCE_PRIMARY.set(previous);
        }
    }

    static boolean primaryForced() {
        return FORCE_PRIMARY.get();
    }

    static void recordTarget(String target) {
        LAST_TARGET.set(target);
    }

    public static String lastTarget() {
        String t = LAST_TARGET.get();
        LAST_TARGET.remove();
        return t == null ? PRIMARY : t;
    }
}
