package co.yixiang.yshop.module.member.service.cocoflash;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;

/** Suppress provider and transport events only while this thread exchanges login codes. */
public final class WechatSdkLogGuard implements AutoCloseable {
    private static final ThreadLocal<Integer> DEPTH = new ThreadLocal<>();
    private static LoggerContext installed;

    private WechatSdkLogGuard() { Integer depth = DEPTH.get(); DEPTH.set(depth == null ? 1 : depth + 1); }

    public static synchronized WechatSdkLogGuard enter() {
        if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context))
            throw new IllegalStateException("Unsupported logging backend");
        if (installed != context || context.getTurboFilterList().stream().noneMatch(f -> f instanceof ProviderFilter)) {
            ProviderFilter filter = new ProviderFilter();
            filter.setContext(context);
            filter.start();
            context.addTurboFilter(filter);
            installed = context;
        }
        return new WechatSdkLogGuard();
    }

    @Override public void close() {
        int depth = DEPTH.get() - 1;
        if (depth <= 0) DEPTH.remove(); else DEPTH.set(depth);
    }

    public static final class ProviderFilter extends TurboFilter {
        @Override public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable t) {
            String name = logger.getName();
            if (DEPTH.get() != null && DEPTH.get() > 0 && (name.startsWith("cn.binarywang.wx.") || name.startsWith("me.chanjar.weixin.")
                    || name.startsWith("org.apache.http.") || name.startsWith("org.apache.hc.")
                    || name.startsWith("okhttp3.") || name.startsWith("reactor.netty.http.client.")
                    || name.startsWith("org.springframework.web.client."))) return FilterReply.DENY;
            return FilterReply.NEUTRAL;
        }
    }
}
