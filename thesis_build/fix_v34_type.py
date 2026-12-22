from pathlib import Path
p = Path(r"D:\AAAA-ProjectAgent\platform-server\src\main\resources\db\migration\V34__large_org_and_approval_routes.sql")
t = p.read_text(encoding="utf-8")
old = """INSERT INTO public.md_department (code, name, parent_dept_id, manager, headcount, company_id, region_id, org_level, status, description, sort_no)
VALUES
('HR', '人力资源中心', 4, '王敏', 36, 1, NULL, 2, 'ACTIVE', '招聘、绩效、员工关系、组织发展', 10),
('IT', '信息技术部', 4, '张明', 48, 1, NULL, 2, 'ACTIVE', 'ERP、数据平台、信息安全、OA', 20),
('RND', '研发中心', 4, '赵博', 260, 1, NULL, 2, 'ACTIVE', '创新药与仿制药研发', 30),
('QA', '质量管理部', 4, '周敏', 45, 1, NULL, 2, 'ACTIVE', 'GMP 质量体系与放行', 40),
('MKT', '市场部', 2, '林悦', 52, 1, NULL, 2, 'ACTIVE', '产品策略、学术推广、品牌', 50),
('ADMIN', '行政部', 4, '孙丽', 28, 1, NULL, 2, 'ACTIVE', '行政、后勤、会议', 60),
('PROC', '采购部', 3, '陈刚', 32, 1, NULL, 2, 'ACTIVE', '原料、辅料、包材采购', 70),
('MFG', '生产中心', 4, '吴强', 380, 1, NULL, 2, 'ACTIVE', '固体制剂、口服液生产', 80),
('WMS', '仓储物流部', 3, '徐涛', 64, 1, NULL, 2, 'ACTIVE', '成品仓、原料仓、运输', 90),
('MED', '医学部', 4, '郑雪', 40, 1, NULL, 2, 'ACTIVE', '医学事务、临床研究', 100),
('LEGAL', '法务部', 4, '何静', 18, 1, NULL, 2, 'ACTIVE', '合同、合规、知识产权', 110),
('SALES-EAST', '华东销售部', 2, '李明', 86, 1, 1, 3, 'ACTIVE', '华东区域销售', 120),
('SALES-SOUTH', '华南销售部', 2, '陈强', 72, 1, 2, 3, 'ACTIVE', '华南区域销售', 130),
('SALES-NORTH', '华北销售部', 2, '孙磊', 68, 1, 3, 3, 'ACTIVE', '华北区域销售', 140),
('SALES-SW', '西南销售部', 2, '吴刚', 54, 1, 5, 3, 'ACTIVE', '西南区域销售', 150)
ON CONFLICT (code) DO NOTHING;"""
new = """INSERT INTO public.md_department (code, name, type, parent_dept_id, manager, headcount, company_id, region_id, org_level, status, description, sort_no)
VALUES
('HR', '人力资源中心', 'FUNCTION', 4, '王敏', 36, 1, NULL, 2, 'ACTIVE', '招聘、绩效、员工关系、组织发展', 10),
('IT', '信息技术部', 'FUNCTION', 4, '张明', 48, 1, NULL, 2, 'ACTIVE', 'ERP、数据平台、信息安全、OA', 20),
('RND', '研发中心', 'FUNCTION', 4, '赵博', 260, 1, NULL, 2, 'ACTIVE', '创新药与仿制药研发', 30),
('QA', '质量管理部', 'FUNCTION', 4, '周敏', 45, 1, NULL, 2, 'ACTIVE', 'GMP 质量体系与放行', 40),
('MKT', '市场部', 'FUNCTION', 2, '林悦', 52, 1, NULL, 2, 'ACTIVE', '产品策略、学术推广、品牌', 50),
('ADMIN', '行政部', 'FUNCTION', 4, '孙丽', 28, 1, NULL, 2, 'ACTIVE', '行政、后勤、会议', 60),
('PROC', '采购部', 'FUNCTION', 3, '陈刚', 32, 1, NULL, 2, 'ACTIVE', '原料、辅料、包材采购', 70),
('MFG', '生产中心', 'FUNCTION', 4, '吴强', 380, 1, NULL, 2, 'ACTIVE', '固体制剂、口服液生产', 80),
('WMS', '仓储物流部', 'FUNCTION', 3, '徐涛', 64, 1, NULL, 2, 'ACTIVE', '成品仓、原料仓、运输', 90),
('MED', '医学部', 'FUNCTION', 4, '郑雪', 40, 1, NULL, 2, 'ACTIVE', '医学事务、临床研究', 100),
('LEGAL', '法务部', 'FUNCTION', 4, '何静', 18, 1, NULL, 2, 'ACTIVE', '合同、合规、知识产权', 110),
('SALES-EAST', '华东销售部', 'SALES', 2, '李明', 86, 1, 1, 3, 'ACTIVE', '华东区域销售', 120),
('SALES-SOUTH', '华南销售部', 'SALES', 2, '陈强', 72, 1, 2, 3, 'ACTIVE', '华南区域销售', 130),
('SALES-NORTH', '华北销售部', 'SALES', 2, '孙磊', 68, 1, 3, 3, 'ACTIVE', '华北区域销售', 140),
('SALES-SW', '西南销售部', 'SALES', 2, '吴刚', 54, 1, 5, 3, 'ACTIVE', '西南区域销售', 150)
ON CONFLICT (code) DO NOTHING;"""
if old not in t:
    raise SystemExit("insert block not found")
p.write_text(t.replace(old, new), encoding="utf-8")
print("patched")
