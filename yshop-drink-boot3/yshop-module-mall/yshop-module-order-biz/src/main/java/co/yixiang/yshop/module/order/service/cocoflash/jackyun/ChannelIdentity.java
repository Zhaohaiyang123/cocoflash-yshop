package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Private process configuration, scoped to the existing synthetic order fixture. */
public final class ChannelIdentity {
    private final String reference, name, recoverySource, binding;
    private final int saleMethod;
    public ChannelIdentity(String reference, String name, String recoverySource) {
        this(reference, name, recoverySource, null);
    }
    public ChannelIdentity(String reference, String name, String recoverySource, String configuredMethod) {
        boolean absent=reference==null && name==null;
        if (configuredMethod != null && !"2".equals(configuredMethod)) throw new IllegalArgumentException("CHANNEL_CONFIG_INVALID");
        if (configuredMethod != null && absent) throw new IllegalArgumentException("CHANNEL_CONFIG_INVALID");
        this.saleMethod=configuredMethod == null ? 5 : 2;
        if (!absent && (!valid(reference) || !valid(name))) throw new IllegalArgumentException("CHANNEL_CONFIG_INVALID");
        if (recoverySource!=null && (!recoverySource.matches("[1-9][0-9]{0,18}") || absent || !"2".equals(configuredMethod))) throw new IllegalArgumentException("CHANNEL_CONFIG_INVALID");
        this.reference=reference; this.name=name; this.recoverySource=recoverySource;
        this.binding=absent ? null : digest(reference,name, saleMethod);
    }
    public static ChannelIdentity absent() { return new ChannelIdentity(null,null,null); }
    private static boolean valid(String s) { return s!=null && !s.isBlank() && s.equals(s.strip()) && s.length()<=96 && s.codePoints().noneMatch(Character::isISOControl); }
    private static String digest(String a,String b, int method) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((a.length()+":"+a+b.length()+":"+b+(method == 2 ? ":COCOFLASH_SALE_METHOD:2" : "")).getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static boolean scoped(JackyunSaleClient.Order o) {
        return ("CFTEST-"+o.source()).equals(o.buyerAccount()) && "内部测试".equals(o.buyerName())
                && "内部样品勿承运".equals(o.receiverName()) && "00000000000".equals(o.mobile())
                && "内部测试地址，禁止配送".equals(o.address()) && o.logisticType()==6;
    }
    JackyunSaleClient.Order capture(JackyunSaleClient.Order o) throws IOException {
        if (o.channelBinding()!=null) throw new IOException("CHANNEL_BINDING_UNEXPECTED");
        if (binding==null) return o;
        if (!scoped(o)) throw new IOException("CHANNEL_SCOPE");
        return o.bind(binding);
    }
    private boolean mapped(JackyunSaleClient.Order o) throws IOException {
        boolean recovery=Objects.equals(recoverySource,o.source()) && recoverySource!=null;
        if (o.channelBinding()==null && !recovery) return false;
        if (!scoped(o) || binding==null || (o.channelBinding()!=null && !binding.equals(o.channelBinding()))) throw new IOException("CHANNEL_BINDING_UNRESOLVED");
        return true;
    }
    public boolean verifies(JackyunSaleClient.Order o) {
        try { return mapped(o) || (binding==null && o.channelBinding()==null); } catch (IOException e) { return false; }
    }
    int method(JackyunSaleClient.Order o) throws IOException { return mapped(o) ? saleMethod : 5; }
    String account(JackyunSaleClient.Order o) throws IOException { return mapped(o) ? reference : o.buyerAccount(); }
    String name(JackyunSaleClient.Order o) throws IOException { return mapped(o) ? name : o.buyerName(); }
}
