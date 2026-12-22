package com.jiangwei.platform.finance;

import com.jiangwei.platform.org.OrgService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

@Service
@RequiredArgsConstructor
class ReviewSources {
    private final JdbcTemplate db;
    private final FinanceService finance;
    private final OrgService org;

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT,message);
    }

    private Map<String,Object> one(String sql,Object... args) {
        var rows=db.queryForList(sql,args);
        if(rows.size()!=1) throw conflict("原单缺失或匹配不唯一，请核对编号");
        return rows.getFirst();
    }

    Map<String,Object> read(String kind,String key,String month) {
        return switch(kind) {
            case "CLOSE","CORRECT" -> period(month);
            case "CHECK" -> {
                var issues=finance.monthReview(month).stream().filter(r->key.equals(r.get("document_no"))).toList();
                var evidence=new LinkedHashMap<String,Object>();
                evidence.put("document_no",key);
                evidence.put("exceptions",issues);
                evidence.put("sources",db.queryForList("""
                    SELECT 'invoice' kind,id FROM public.fin_invoice WHERE invoice_no=?
                    UNION ALL SELECT 'credit',id FROM fin.credit_note WHERE credit_note_no=?
                    UNION ALL SELECT 'ap',id FROM fin.ap_payable WHERE payable_no=? ORDER BY 1,2
                    """,key,key,key));
                evidence.put("amount",issues.stream().map(r->r.get("amount")).filter(Objects::nonNull).findFirst().orElse(null));
                evidence.put("compared",issues.stream().map(r->r.get("compared")).filter(Objects::nonNull).findFirst().orElse(null));
                yield evidence;
            }
            case "AR" -> one("""
                SELECT i.id,i.invoice_no,i.customer_id,i.issue_date,i.status,i.amount,i.paid_amount,
                  i.amount-i.paid_amount-c.credits AS balance,c.credits,p.received,i.xmin::text AS version,
                  o.order_no,d.delivery_no,p.receipts
                FROM public.fin_invoice i LEFT JOIN sales.sales_order o ON i.sales_order_id=o.id
                LEFT JOIN sc.outbound_delivery d ON d.id=i.outbound_delivery_id
                CROSS JOIN LATERAL (SELECT coalesce(sum(amount),0) credits FROM fin.credit_note
                  WHERE invoice_id=i.id AND status='ISSUED') c
                CROSS JOIN LATERAL (SELECT coalesce(sum(amount),0) received,
                  string_agg(payment_no,', ' ORDER BY id) receipts FROM public.fin_payment WHERE invoice_id=i.id) p
                WHERE i.invoice_no=? AND i.invoice_type='AR'
                """,key);
            case "HANDOVER" -> {
                var e=one("SELECT id,status,employee_no FROM org.employee WHERE employee_no=?",key);
                long id=((Number)e.get("id")).longValue();
                e.putAll(org.impact(id));
                e.put("pending",db.queryForList("""
                    SELECT DISTINCT r.id,r.request_no FROM oa.request r LEFT JOIN oa.request_step s ON r.id=s.request_id
                    JOIN org.employee e ON e.id=? WHERE r.status='PENDING' AND
                    (r.applicant_employee_id=e.id OR r.applicant_id=e.user_id OR (s.approver_id=e.id AND s.status='PENDING'))
                    ORDER BY r.id
                    """,id));
                e.put("subordinates",db.queryForList("SELECT employee_no FROM org.employee WHERE manager_id=? AND status='ACTIVE' ORDER BY id",id));
                yield e;
            }
            case "COUNT","LOSS","TRACE" -> batch(key);
            case "RETURN" -> one("""
                SELECT r.id,r.return_no,r.quantity,r.refund_amount,r.status,r.finance_status,
                i.invoice_no,i.amount,o.rep_id,o.order_no,o.order_date,c.credit_note_no,c.amount AS credit,
                c.status AS credit_status,l.id AS ledger_id,l.clawback_amount,l.applied_amount,l.status AS ledger_status
                FROM sc.return_order r JOIN fin.credit_note c ON c.return_order_id=r.id
                JOIN sc.outbound_delivery d ON d.id=r.original_delivery_id AND c.delivery_id=d.id
                JOIN public.fin_invoice i ON i.id=c.invoice_id AND d.invoice_id=i.id AND i.outbound_delivery_id=d.id
                JOIN sales.sales_order o ON o.id=d.sales_order_id AND o.id=i.sales_order_id
                LEFT JOIN perf.bonus_clawback_ledger l ON l.source_id=r.id AND l.source_type='RETURN_ORDER'
                WHERE r.return_no=?
                """,key);
            default -> throw conflict("未知原单类型");
        };
    }

    private Map<String,Object> batch(String key) {
        var data=one("""
            SELECT id,warehouse_id,drug_id,batch_no,quantity,locked_qty,unit_cost,quality_status,expiry_date,xmin::text AS version
            FROM public.sc_inventory WHERE id::text=?
            """,key);
        Object product=data.get("drug_id"), batch=data.get("batch_no");
        data.put("production",db.queryForList("""
            SELECT r.id,r.order_no,r.report_qty,r.quality_status,m.material_batch_no,m.quantity
            FROM sc.production_report r LEFT JOIN sc.production_report_material m ON m.report_id=r.id
            WHERE r.product_id=? AND r.batch_no=? ORDER BY r.id,m.material_batch_no
            """,product,batch));
        data.put("quality",db.queryForList("""
            SELECT inspection_no,result,inspected_at FROM sc.quality_inspection
            WHERE product_id=? AND batch_no=? ORDER BY id
            """,product,batch));
        data.put("recalls",db.queryForList("""
            SELECT id,recall_no,status FROM sc.recall_task WHERE product_id=? AND batch_no=? ORDER BY id
            """,product,batch));
        data.put("shipments",db.queryForList("""
            SELECT d.delivery_no,b.quantity,o.order_no,o.customer_name,r.return_no,r.status AS return_status
            FROM sc.outbound_delivery_batch b JOIN sc.outbound_delivery d ON d.id=b.delivery_id
            JOIN sales.sales_order o ON o.id=d.sales_order_id LEFT JOIN sc.return_order r ON r.original_delivery_id=d.id
            WHERE b.inventory_id=? ORDER BY b.id,r.id
            """,data.get("id")));
        return data;
    }

    Map<String,Object> period(String month) {
        var data=new LinkedHashMap<String,Object>();
        data.put("month",month);
        data.put("locked",db.queryForObject("SELECT EXISTS(SELECT FROM fin.period_lock WHERE period=?)",Boolean.class,month));
        data.put("exceptions",finance.monthReview(month));
        data.put("pending",db.queryForList("""
            SELECT '费用' kind,expense_no document,status FROM public.fin_expense
              WHERE to_char(expense_date,'YYYY-MM')=? AND (status LIKE 'PENDING%' OR status='DRAFT')
            UNION ALL SELECT '工资',batch_no,status FROM fin.payroll_batch
              WHERE to_char(period_month,'YYYY-MM')=? AND status NOT IN ('PAID','CANCELLED','REJECTED')
            UNION ALL SELECT '调薪',adjustment_no,status FROM fin.payroll_adjustment
              WHERE to_char(period_month,'YYYY-MM')=? AND status LIKE 'PENDING%'
            UNION ALL SELECT '追回待复核',r.return_no,l.status FROM perf.bonus_clawback_ledger l
              JOIN sc.return_order r ON l.source_type='RETURN_ORDER' AND l.source_id=r.id
              JOIN fin.credit_note c ON c.return_order_id=r.id WHERE to_char(c.credit_date,'YYYY-MM')=? AND l.status='REVIEW'
            ORDER BY 1,2
            """,month,month,month,month));
        data.put("documents",db.queryForList("""
            SELECT '开票' kind,i.invoice_no document,i.amount,i.status,o.order_no related,d.delivery_no delivery
            FROM public.fin_invoice i LEFT JOIN sales.sales_order o ON o.id=i.sales_order_id
            LEFT JOIN sc.outbound_delivery d ON d.id=i.outbound_delivery_id WHERE to_char(i.issue_date,'YYYY-MM')=?
            UNION ALL SELECT '收款',p.payment_no,p.amount,NULL,i.invoice_no,NULL FROM public.fin_payment p
            JOIN public.fin_invoice i ON i.id=p.invoice_id WHERE to_char(p.payment_date,'YYYY-MM')=?
            UNION ALL SELECT '贷项',c.credit_note_no,c.amount,c.status,r.return_no,d.delivery_no FROM fin.credit_note c
            LEFT JOIN sc.return_order r ON r.id=c.return_order_id LEFT JOIN sc.outbound_delivery d ON d.id=c.delivery_id
            WHERE to_char(c.credit_date,'YYYY-MM')=?
            UNION ALL SELECT '付款',p.payment_no,p.amount,NULL,a.payable_no,NULL FROM fin.ap_payment p
            JOIN fin.ap_payable a ON a.id=p.payable_id WHERE to_char(p.payment_date,'YYYY-MM')=?
            UNION ALL SELECT '费用',expense_no,amount,status,NULL,NULL FROM public.fin_expense
            WHERE to_char(expense_date,'YYYY-MM')=?
            UNION ALL SELECT '工资',batch_no,total_amount,status,NULL,NULL FROM fin.payroll_batch WHERE to_char(period_month,'YYYY-MM')=?
            UNION ALL SELECT '应付',payable_no,amount,status,invoice_no,NULL FROM fin.ap_payable WHERE to_char(created_at,'YYYY-MM')=?
            ORDER BY 1,2
            """,month,month,month,month,month,month,month));
        return data;
    }
}
