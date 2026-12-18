package co.yixiang.yshop.module.order.service.cocoflash;

import java.sql.*;
import java.time.LocalDateTime;

/** Compares recorded facts without inventing an earlier payment observation. */
final class PaymentChronology {
    private PaymentChronology() { }
    static boolean approvedWithoutReceipt(Connection c,String no,boolean lock) throws SQLException {
        String suffix=lock?" FOR UPDATE":"";
        boolean approved=false, receipt=false;
        try(var p=c.prepareStatement("SELECT action FROM cocoflash_jky_sale_command WHERE source_no=?"+suffix)) {
            p.setString(1,no);try(var r=p.executeQuery()){while(r.next()) if("AUDIT".equals(r.getString(1)) || "REAUDIT".equals(r.getString(1))) approved=true;}
        }
        try(var p=c.prepareStatement("SELECT phase,active_action,wms_observed_at FROM cocoflash_jky_sale WHERE source_no=?"+suffix)) {
            p.setString(1,no);try(var r=p.executeQuery()){if(r.next()) {
                String phase=r.getString(1),action=r.getString(2);
                if((phase!=null && java.util.Set.of("REVIEWED","SUBMITTED","WAREHOUSE_CONFIRMED").contains(phase)) || r.getTimestamp(3)!=null || (("DISPATCHING".equals(phase) || "RECONCILE".equals(phase)) && ("AUDIT".equals(action) || "REAUDIT".equals(action)))) approved=true;
            }}
        }
        try(var p=c.prepareStatement("SELECT observed_at FROM cocoflash_payment_receipt WHERE order_no=?"+suffix)) {
            p.setString(1,no);try(var r=p.executeQuery()){receipt=r.next();}
        }
        return approved && !receipt;
    }
    static boolean valid(Connection c,String no,boolean requireAudit,boolean lock) throws SQLException {
        String suffix=lock?" FOR UPDATE":"";
        Timestamp held,requested,paid,observed;
        try(var p=c.prepareStatement("SELECT s.held_observed_at,t.created_at,t.paid_at,r.observed_at FROM cocoflash_jky_sale s JOIN cocoflash_mock_wechat_trade t ON t.order_no=s.source_no JOIN cocoflash_payment_receipt r ON r.order_no=s.source_no WHERE s.source_no=?"+suffix)) {
            p.setString(1,no);try(var r=p.executeQuery()){if(!r.next())return false;held=r.getTimestamp(1);requested=r.getTimestamp(2);paid=r.getTimestamp(3);observed=r.getTimestamp(4);if(r.next())return false;}
        }
        if(held==null || requested==null || paid==null || observed==null || requested.before(held) || paid.before(requested) || observed.before(paid) || observed.toLocalDateTime().isAfter(LocalDateTime.now()))return false;
        Timestamp audit=null,reaudit=null,wms=null; boolean direct=false;
        try(var p=c.prepareStatement("SELECT action,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=?"+suffix)) {
            p.setString(1,no);try(var r=p.executeQuery()){while(r.next()){if("AUDIT".equals(r.getString(1)))audit=r.getTimestamp(2);if("REAUDIT".equals(r.getString(1)))reaudit=r.getTimestamp(2);}}
        }
        try(var p=c.prepareStatement("SELECT wms_observed_at,active_action,JSON_UNQUOTE(JSON_EXTRACT(observation_json,'$.diagnostic')) FROM cocoflash_jky_sale WHERE source_no=?"+suffix)) {p.setString(1,no);try(var r=p.executeQuery()){if(!r.next())return false;wms=r.getTimestamp(1);direct="AUDIT".equals(r.getString(2)) && co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger.DIRECT_WAREHOUSE.equals(r.getString(3));}}
        return (!requireAudit || audit!=null) && (audit==null || !audit.before(observed)) && (reaudit==null || audit!=null && !reaudit.before(audit)) && (wms==null || direct && reaudit==null && audit!=null && !wms.before(audit) || reaudit!=null && !wms.before(reaudit));
    }
}
