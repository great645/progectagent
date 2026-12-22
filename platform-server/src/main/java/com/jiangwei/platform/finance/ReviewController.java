package com.jiangwei.platform.finance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.jiangwei.platform.finance.ReviewSources.conflict;

@RestController
@RequestMapping("/api/v1/reviews")
@RequiredArgsConstructor
public class ReviewController {
    private final ReviewSources sources;
    private final ReviewAdvice advice;
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final ReviewPosting posting;

    record Draft(String kind,String key,String month,BigDecimal proposed,String reference,String note,Long assignee,String recipientNo,String items,String snapshot) {}
    record Step(String action,String note,String diagnosis) {}

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch(Exception e) { throw new IllegalStateException(e); }
    }
    private static String required(String value,int length) {
        if(value==null || value.isBlank() || value.strip().length()>length) throw conflict("请完整填写表单并检查字段长度");
        return value.strip();
    }
    private static String area(String kind) {
        return switch(required(kind,20)) {
            case "CHECK","AR","CLOSE","CORRECT","RETURN" -> "FINANCE";
            case "HANDOVER" -> "HR";
            case "COUNT","LOSS","TRACE" -> "SUPPLY_CHAIN";
            default -> throw conflict("未知任务类型");
        };
    }
    private long authorize(String area) {
        FinanceRoles.require("无权访问该领域的原单和历史",area,"ADMIN");
        var actor=CurrentActor.current();
        if(actor.userId()==null || !Set.of("HR","FINANCE","SUPPLY_CHAIN").contains(area))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"当前账号不可用");
        return actor.userId();
    }
    private String month(String m) {
        try { return YearMonth.parse(required(m,7)).toString(); }
        catch(DateTimeException e) { throw conflict("期间格式应为 YYYY-MM"); }
    }
    private String key(Draft d) {
        return Set.of("CLOSE","CORRECT").contains(d.kind())?month(d.month()):required(d.key(),80);
    }
    private static final String PEOPLE="""
        SELECT id,display_name,username FROM public.sys_user u WHERE role IN (?,'ADMIN')
        AND NOT EXISTS(SELECT FROM org.employee e WHERE e.user_id=u.id AND e.status<>'ACTIVE')
        """;

    private long signedIn() {
        var actor=CurrentActor.current();
        if(actor.userId()==null) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"请先登录");
        return actor.userId();
    }

    @GetMapping("/handover")
    public ApiResponse<?> inbox() {
        return ApiResponse.ok(db.queryForList("""
            SELECT c.id,c.source_key,c.handover_items,c.reference,c.period FROM fin.review_case c
            JOIN org.employee e ON e.user_id=c.recipient AND e.status='ACTIVE'
            WHERE c.kind='HANDOVER' AND c.recipient=? AND c.signed_at IS NULL AND c.state IN ('ACTIVE','REVIEW')
            ORDER BY c.id DESC
            """,signedIn()));
    }

    @PostMapping("/handover/{id}")
    @Transactional
    public ApiResponse<?> sign(@PathVariable long id,@RequestBody Step step) {
        long uid=signedIn();
        if(db.update("""
           UPDATE fin.review_case c SET signed_at=now()
           WHERE c.id=? AND c.kind='HANDOVER' AND c.recipient=? AND c.signed_at IS NULL AND c.state IN ('ACTIVE','REVIEW')
             AND EXISTS(SELECT FROM org.employee e WHERE e.user_id=c.recipient AND e.status='ACTIVE')
           """,id,uid)!=1) throw conflict("请核对待签收任务和接收人");
        event(id,uid,"SIGN",step.note());
        return ApiResponse.ok(Map.of("id",id));
    }

    @GetMapping
    public ApiResponse<?> list(@RequestParam String area) {
        long uid=authorize(area);
        var cases=db.queryForList("""
            SELECT c.*,e.events FROM fin.review_case c CROSS JOIN LATERAL (
              SELECT jsonb_agg(to_jsonb(v) ORDER BY v.id)::text events FROM fin.review_event v WHERE v.case_id=c.id
            ) e WHERE c.area=? ORDER BY c.id DESC
            """,area);
        cases.forEach(r->{ for(String name:List.of("evidence","advice")) r.put(name,r.get(name).toString()); });
        return ApiResponse.ok(Map.of("cases",cases,"me",uid,"posting",posting.enabled,"labels",ReviewAdvice.labels,
                "people",db.queryForList(PEOPLE+" ORDER BY id",area)));
    }

    @GetMapping("/documents")
    public ApiResponse<?> documents(@RequestParam String period) {
        FinanceRoles.require("无权查看财务报表","ADMIN","FINANCE","MANAGEMENT");
        var source=sources.period(month(period));
        return ApiResponse.ok(Map.of("documents",source.get("documents"),"locked",source.get("locked")));
    }

    @GetMapping("/matches")
    public ApiResponse<?> matches(@RequestParam long customer,@RequestParam BigDecimal amount) {
        authorize("FINANCE");
        if(amount.signum()<=0 || amount.scale()>2) throw conflict("请填写到账金额");
        var rows=db.queryForList("""
            SELECT i.invoice_no,i.due_date,i.amount-i.paid_amount-c.credits balance,
              i.amount-i.paid_amount-c.credits-? difference
            FROM public.fin_invoice i
            CROSS JOIN LATERAL (SELECT coalesce(sum(amount),0) credits FROM fin.credit_note
               WHERE invoice_id=i.id AND status='ISSUED') c
            WHERE i.customer_id=? AND i.invoice_type='AR' AND i.status IN ('ISSUED','PARTIAL','OVERDUE')
              AND i.issue_date<=current_date AND i.paid_amount=(SELECT coalesce(sum(amount),0) FROM public.fin_payment WHERE invoice_id=i.id)
              AND i.amount-i.paid_amount-c.credits>0
            ORDER BY abs(i.amount-i.paid_amount-c.credits-?),i.invoice_no LIMIT 20
            """,amount,customer,amount);
        return ApiResponse.ok(rows);
    }

    @PostMapping("/preview")
    public ApiResponse<?> preview(@RequestBody Draft d) {
        authorize(area(d.kind()));
        var source=sources.read(d.kind(),key(d),month(d.month()));
        return ApiResponse.ok(Map.of("source",source,"snapshot",json(source),
                "advice",advice.suggest(d.kind(),key(d),source,d.proposed())));
    }

    private void event(long id,long uid,String action,String note) {
        db.update("INSERT INTO fin.review_event(case_id,actor,action,note) VALUES (?,?,?,?)",id,uid,action,required(note,500));
    }

    @PostMapping
    @Transactional
    public ApiResponse<?> assign(@RequestBody Draft d) {
        String area=area(d.kind());
        long uid=authorize(area);
        String k=key(d),m=month(d.month());
        var source=sources.read(d.kind(),k,m);
        if("CHECK".equals(d.kind()) && ((List<?>)source.get("exceptions")).isEmpty()) throw conflict("本期该单没有待处理差异");
        if(!json(source).equals(d.snapshot())) throw conflict("原单已变化，请重新查证");
        if(db.queryForList(PEOPLE+" AND id=?",area,d.assignee()).isEmpty()) throw conflict("接单人不在授权范围内");
        if(Set.of("AR","RETURN","COUNT","LOSS").contains(d.kind())) {
            var n=d.proposed();
            if(n==null || n.signum()<0 || n.scale()>2 || n.precision()-n.scale()>14
                    || (Set.of("AR","LOSS").contains(d.kind()) && n.signum()==0)) throw conflict("请核对金额或数量");
            if(Set.of("COUNT","LOSS").contains(d.kind()) && (n.stripTrailingZeros().scale()>0 || n.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE))>0))
                throw conflict("库存数量必须为非负整数");
        } else if(d.proposed()!=null) throw conflict("该类任务无需填写金额或数量");
        if("CORRECT".equals(d.kind()) && !Boolean.TRUE.equals(source.get("locked"))) throw conflict("请先核对锁定期间");
        var id=db.queryForObject("""
            INSERT INTO fin.review_case(kind,source_key,area,period,evidence,proposed,reference,description,creator,assignee,advice)
            VALUES (?,?,?,?,?::jsonb,?,?,?,?,?,?::jsonb) RETURNING id
            """,Long.class,d.kind(),k,area,m,json(source),d.proposed(),required(d.reference(),40),required(d.note(),500),uid,
                d.assignee(),json(advice.suggest(d.kind(),k,source,d.proposed())));
        if(d.kind().equals("HANDOVER")) {
            var users=db.queryForList("""
                SELECT user_id FROM org.employee WHERE employee_no=? AND employee_no<>? AND user_id IS NOT NULL AND status='ACTIVE'
                """,Long.class,required(d.recipientNo(),80),k);
            if(users.size()!=1) throw conflict("请填写另一名在职且已绑定账号的接收人工号");
            db.update("UPDATE fin.review_case SET recipient=?,handover_items=? WHERE id=?",users.getFirst(),required(d.items(),500),id);
        }
        event(id,uid,"ASSIGN",d.note());
        return ApiResponse.ok(Map.of("id",id));
    }

    @PostMapping("/{id}")
    @Transactional
    public ApiResponse<?> advance(@PathVariable long id,@RequestBody Step step) {
        var rows=db.queryForList("SELECT * FROM fin.review_case WHERE id=? FOR UPDATE",id);
        if(rows.isEmpty()) throw conflict("任务不存在");
        var row=rows.getFirst();
        long uid=authorize((String)row.get("area"));
        String state=(String)row.get("state"),action=required(step.action(),16);
        boolean mine=Objects.equals(uid,row.get("assignee"));
        String next=switch(action) {
            case "TAKE" -> mine && state.equals("ASSIGNED")?"ACTIVE":null;
            case "SUBMIT" -> mine && state.equals("ACTIVE")?"REVIEW":null;
            case "SEND_BACK" -> !mine && state.equals("REVIEW")?"ACTIVE":null;
            case "CANCEL" -> Objects.equals(uid,row.get("creator")) && !Set.of("CLOSED","CANCELLED").contains(state)?"CANCELLED":null;
            case "CLOSE" -> !mine && state.equals("REVIEW")?"CLOSED":null;
            default -> null;
        };
        if(next==null) throw conflict("状态或经办身份不匹配，接单人不得复核本人处理结果");
        event(id,uid,action,step.note());
        String diagnosis=null;
        if(next.equals("CLOSED")) {
            diagnosis=required(step.diagnosis(),20);
            if(!ReviewAdvice.labels.containsKey(diagnosis)) throw conflict("请选择实际核查方向");
            String kind=(String)row.get("kind"),m=(String)row.get("period"),key=(String)row.get("source_key");
            var e=sources.read(kind,key,m);
            if(kind.equals("CHECK") && (!((List<?>)e.get("exceptions")).isEmpty() ||
                    !db.queryForObject("SELECT (evidence->'sources')=?::jsonb FROM fin.review_case WHERE id=?",
                            Boolean.class,json(e.get("sources")),id))) throw conflict("重新查验仍有差异，请退回处理");
            if(!Set.of("HANDOVER","CHECK").contains(kind) && !db.queryForObject("SELECT evidence=?::jsonb FROM fin.review_case WHERE id=?",Boolean.class,json(e),id))
                throw conflict("原单已变化，请撤销并重新核验");
            posting.finish(row,e);
        }
        db.update("UPDATE fin.review_case SET state=?,diagnosis=? WHERE id=?",next,diagnosis,id);
        return ApiResponse.ok(Map.of("id",id,"state",next));
    }
}
