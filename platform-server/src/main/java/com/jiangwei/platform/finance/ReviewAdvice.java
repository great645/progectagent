package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Local instance-based classifier. Never consumes free-text notes or chooses posting amounts. */
@Service
@RequiredArgsConstructor
class ReviewAdvice {
    private final JdbcTemplate db;
    static final Map<String,String> labels=Map.of("SOURCE","核对原单与关联凭证","AMOUNT","复算数量和金额",
            "AUTH","补充授权与交接签收","QUALITY","核查批次、质检和召回","MATCH","核验匹配关系并复核执行条件");
    private record Neighbor(long id,String label,double distance) {}

    private static double number(Object v) { return v instanceof Number n ? n.doubleValue() : 0; }
    static List<Double> features(Map<String,Object> e,Number proposed) {
        double base=Math.max(1,Math.abs(number(e.getOrDefault("balance",e.getOrDefault("quantity",e.get("refund_amount"))))));
        var v=new ArrayList<Double>();
        v.add(proposed==null?0:Math.min(2,proposed.doubleValue()/base));
        v.add(proposed==null?0:Math.signum(proposed.doubleValue()-base));
        for(String field:List.of("paid_amount","credits","locked_qty","approvals","payroll","customers","routes","departments","reports"))
            v.add(Math.signum(number(e.get(field))));
        for(String field:List.of("production","quality","recalls","shipments","exceptions","documents"))
            v.add(e.get(field) instanceof List<?> rows ? Math.log1p(rows.size()) : 0d);
        for(String kind:List.of("LINK","COST","RECEIPT","PAYABLE","CREDIT"))
            v.add(e.get("exceptions") instanceof List<?> items && items.stream().anyMatch(i->i instanceof Map<?,?> r && kind.equals(r.get("kind")))?2d:0d);
        v.add(number(e.get("paid_amount"))==number(e.get("received"))?0d:1d);
        v.add(number(e.get("credit"))==number(e.get("refund_amount"))?0d:1d);
        return v;
    }

    Map<String,Object> suggest(String kind,String key,Map<String,Object> evidence,Number proposed) {
        var vector=features(evidence,proposed);
        var near=db.query("""
            SELECT id,diagnosis, ARRAY(SELECT value::float8 FROM jsonb_array_elements_text(advice->'features')) AS sample
            FROM fin.review_case WHERE kind=? AND source_key<>? AND state='CLOSED' AND diagnosis IS NOT NULL
              AND advice->>'model'='knn-v1'
            """,(rs,i)->{
                Double[] sample=(Double[])rs.getArray("sample").getArray();
                double sum=0;
                for(int n=0;n<vector.size();n++) sum+=Math.pow(vector.get(n)-sample[n],2);
                return new Neighbor(rs.getLong(1),rs.getString(2),Math.sqrt(sum));
            },kind,key).stream().sorted(Comparator.comparingDouble(Neighbor::distance).thenComparingLong(Neighbor::id)).limit(3).toList();
        var votes=new TreeMap<String,Integer>();
        near.forEach(r->votes.merge(r.label(),1,Integer::sum));
        String label=near.size()<3 || near.getLast().distance()>1.0?"":votes.keySet().stream().filter(k->votes.get(k)>=2).findFirst().orElse("");
        if("AR".equals(kind) && (number(evidence.get("paid_amount"))!=number(evidence.get("received"))
                || number(proposed)>number(evidence.get("balance")))) label="";
        String rule=switch(kind) {
            case "CHECK" -> "核对差异 "+((List<?>)evidence.get("exceptions")).stream().map(o->{
                var r=(Map<?,?>)o;
                return switch(String.valueOf(r.get("kind"))) {
                    case "COST" -> "出库批次成本";
                    case "CREDIT" -> "退货和贷项";
                    case "RECEIPT" -> "应收流水";
                    case "PAYABLE" -> "应付凭证";
                    default -> "订单与出库关联";
                }+"（"+r.get("document_no")+"）";
            }).toList()+"，提交原单凭证后重新查验";
            case "AR" -> number(evidence.get("paid_amount"))!=number(evidence.get("received"))?"发票已收与流水不符，暂停核销":number(proposed)>number(evidence.get("balance"))?"到账超出未收余额，暂停核销并核查差额":"核对付款凭证、客户、未收余额与贷项";
            case "COUNT","LOSS" -> "核查实盘、锁定量、批号与报损凭证";
            case "HANDOVER" -> "逐项核实审批、客户、下属、固定节点和账号交接";
            case "RETURN" -> "核实原订单、红字贷项及批准追回金额，退款额不能直接作为奖金";
            case "TRACE" -> "沿用料、报工、质检、发货和召回核查断点";
            default -> "核对本期单据、差异和负责人批准凭证";
        };
        return Map.of("model","knn-v1","features",vector,"neighbors",near.stream().map(n->Map.of("id",n.id(),"label",n.label(),"distance",n.distance())).toList(),
                "prediction",label,"draft",label.isEmpty()?rule:labels.get(label)+"。"+rule);
    }
}
