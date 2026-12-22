from pathlib import Path

p = Path(r"D:\AAAA-ProjectAgent\docs\最终交付验收清单.md")
t = p.read_text(encoding="utf-8")
old = """admin       / demo123  ADMIN
hr001       / demo123  MEMBER
zhangwei    / demo123  SALES_REP
liming      / demo123  SALES_MANAGER
huang       / demo123  SALES_DIRECTOR
finance01   / demo123  FINANCE
supply01    / demo123  SUPPLY_CHAIN
manager01   / demo123  MANAGEMENT"""
new = """admin        / demo123                 系统管理员
liujianguo   / liujianguodemo123        MANAGEMENT（管理层）
chenjing     / chenjingdemo123          FINANCE（财务）
wangqiang    / wangqiangdemo123         SUPPLY_CHAIN（供应链）
liming       / limingdemo123            SALES_MANAGER（销售主管）
huangzong    / huangzongdemo123         SALES_DIRECTOR（销售总监）
zhangming    / zhangmingdemo123         DEPT_MANAGER（IT经理）
xiaoa        / xiaoademo123             MEMBER（IT员工）"""
if old not in t:
    raise SystemExit("account block not found")
p.write_text(t.replace(old, new), encoding="utf-8")

p2 = Path(r"D:\AAAA-ProjectAgent\docs\opencode-go-setup.md")
t2 = p2.read_text(encoding="utf-8")
t2 = t2.replace("登录 `liming / demo123`", "登录 `liming / limingdemo123`")
p2.write_text(t2, encoding="utf-8")
print("patched")
