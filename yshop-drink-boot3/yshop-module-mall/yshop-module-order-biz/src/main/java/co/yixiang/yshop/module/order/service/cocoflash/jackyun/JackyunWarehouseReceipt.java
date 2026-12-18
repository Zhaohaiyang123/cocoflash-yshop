package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import java.sql.*;
import java.util.Objects;

/** Independent same-original WMS witness; all methods are local database operations. */
public final class JackyunWarehouseReceipt {
    private JackyunWarehouseReceipt() { }
    public static boolean matches(Connection c,String sourceNo,String tradeNo,String tradeId,String jobNo,Timestamp observedAt) throws SQLException {
        if (c==null || sourceNo==null || !sourceNo.matches("[1-9][0-9]{0,18}") || !JackyunOrderLedger.token(tradeNo) || !JackyunOrderLedger.token(tradeId) || !JackyunOrderLedger.token(jobNo) || observedAt==null) return false;
        try (var p=c.prepareStatement("SELECT source_no,trade_no,trade_id,job_no,observed_at FROM cocoflash_jky_wms_receipt WHERE source_no=?")) {
            p.setString(1,sourceNo); try(var r=p.executeQuery()) {
                return r.next() && Objects.equals(sourceNo,r.getString(1)) && Objects.equals(tradeNo,r.getString(2)) && Objects.equals(tradeId,r.getString(3)) && Objects.equals(jobNo,r.getString(4)) && observedAt.equals(r.getTimestamp(5)) && !r.next();
            }
        }
    }
    static void record(Connection c,String source,String tradeNo,String tradeId,String job,Timestamp observedAt) throws SQLException {
        try (var p=c.prepareStatement("INSERT INTO cocoflash_jky_wms_receipt(source_no,trade_no,trade_id,job_no,observed_at) VALUES (?,?,?,?,?)")) {
            p.setString(1,source); p.setString(2,tradeNo); p.setString(3,tradeId); p.setString(4,job); p.setTimestamp(5,observedAt); p.executeUpdate();
        }
        if(!matches(c,source,tradeNo,tradeId,job,observedAt)) throw new SQLException("WMS_RECEIPT_MISMATCH");
    }
}
