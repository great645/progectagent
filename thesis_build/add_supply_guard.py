from pathlib import Path

p = Path(r"D:\AAAA-ProjectAgent\platform-server\src\main\java\com\jiangwei\platform\supplychain\SupplyChainController.java")
t = p.read_text(encoding="utf-8").replace("StpUtil.checkLogin();", "requireSupplyRead();")
if "requireSupplyRead()" not in t:
    raise SystemExit("no calls replaced")
idx = t.rfind("}")
helper = '''
    private void requireSupplyRead() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"SUPPLY_CHAIN".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看供应链数据");
        }
    }
'''
t = t[:idx] + helper + t[idx:]
p.write_text(t, encoding="utf-8")
print("patched")
