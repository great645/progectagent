package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;
import static com.jiangwei.platform.finance.ReviewSources.conflict;

@Service
@RequiredArgsConstructor
class ReviewPosting {
    private final JdbcTemplate db;
    @Value("${app.review.posting-enabled:false}") boolean enabled;

    void finish(Map<String,Object> row,Map<String,Object> e) {
        String kind=(String)row.get("kind"),m=(String)row.get("period");
        if(kind.equals("HANDOVER")) {
            if(row.get("signed_at")==null || !db.queryForObject(
                "SELECT EXISTS(SELECT FROM org.employee WHERE user_id=? AND status='ACTIVE')",Boolean.class,row.get("recipient")))
                throw conflict("请由在职接收人在 OA 签收交接清单");
            for(String field:List.of("approvals","payroll","customers","reports","departments","routes"))
                if(((Number)e.get(field)).longValue()>0) throw conflict("交接事项尚未清零，请先处理并签收");
            return;
        }
        if(Set.of("TRACE","CORRECT","CHECK").contains(kind)) return;
        if(!enabled) throw conflict("业务执行权限尚未启用，仅可提交复核");
        BigDecimal n=(BigDecimal)row.get("proposed");
        switch(kind) {
            case "CLOSE" -> {
                if(!YearMonth.parse(m).isBefore(YearMonth.now()) || !((List<?>)e.get("exceptions")).isEmpty()
                    || !((List<?>)e.get("pending")).isEmpty() || ((List<?>)e.get("documents")).isEmpty() || db.queryForObject("""
                    SELECT EXISTS(SELECT FROM fin.review_case WHERE area='FINANCE' AND period=? AND id<>?
                        AND state NOT IN ('CLOSED','CANCELLED'))
                    """,Boolean.class,m,row.get("id"))) throw conflict("仅可锁定已结束、有单据且差异与任务已清理的期间");
                db.update("INSERT INTO fin.period_lock(period,case_id,snapshot) SELECT period,id,evidence FROM fin.review_case WHERE id=?",row.get("id"));
            }
            case "AR" -> {
                if(!YearMonth.now().toString().equals(m) || e.get("balance")==null || n.compareTo((BigDecimal)e.get("balance"))>0 ||
                    e.get("paid_amount")==null || ((BigDecimal)e.get("paid_amount")).compareTo((BigDecimal)e.get("received"))!=0)
                    throw conflict("请核对当期流水、贷项和可核销余额");
                int count=db.update("""
                    UPDATE public.fin_invoice SET paid_amount=paid_amount+?,
                      status=CASE WHEN paid_amount+?=amount THEN 'PAID' ELSE 'PARTIAL' END
                    WHERE id=? AND xmin::text=? AND issue_date<=current_date AND status IN ('ISSUED','OVERDUE','PARTIAL')
                    """,n,n,e.get("id"),e.get("version"));
                if(count!=1) throw conflict("发票状态或版本已变化");
                db.update("INSERT INTO public.fin_payment(payment_no,invoice_id,amount,payment_date) VALUES (?,?,?,current_date)",
                        row.get("reference"),e.get("id"),n);
            }
            case "COUNT","LOSS" -> {
                int target=kind.equals("COUNT")?n.intValueExact():((Number)e.get("quantity")).intValue()-n.intValueExact();
                int count=db.update("""
                    UPDATE public.sc_inventory SET quantity=? WHERE id=? AND xmin::text=? AND ? >= coalesce(locked_qty,0)
                    """,target,e.get("id"),e.get("version"),target);
                if(count!=1 || target<0) throw conflict("库存已变化或调整后低于锁定量");
            }
            case "RETURN" -> {
                if(!"ISSUED".equals(e.get("credit_status")) || !"CLOSED".equals(e.get("status"))
                    || e.get("refund_amount")==null || ((BigDecimal)e.get("credit")).compareTo((BigDecimal)e.get("refund_amount"))!=0
                    || db.update("""
                    UPDATE perf.bonus_clawback_ledger SET clawback_amount=?,status=?,updated_at=now()
                    WHERE id=? AND rep_id=? AND status='REVIEW' AND applied_amount=0
                    """,n,n.signum()==0?"WAIVED":"PENDING",e.get("ledger_id"),e.get("rep_id"))!=1)
                    throw conflict("贷项不符、已处理或历史记录，禁止重复调整");
            }
            default -> throw conflict("未知处理类型");
        }
    }
}
