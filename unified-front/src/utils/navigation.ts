import { TERMINAL_ROLES } from './roleHome';

const ANY_ROLE = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'SUPPLY_CHAIN', 'HR', 'DEPT_MANAGER', 'MEMBER', 'SALES_REP', 'SALES_MANAGER', 'SALES_DIRECTOR'];
const TERMINAL_ALL = [...TERMINAL_ROLES, 'SALES_*'];
const FINANCE_ROLES = ['ADMIN', 'MANAGEMENT', 'FINANCE'];
const APPROVAL_ROLES = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'HR', 'DEPT_MANAGER', 'SALES_MANAGER', 'SALES_DIRECTOR'];
const KNOWLEDGE_ROLES = ['ADMIN', 'MEMBER', 'HR', 'DEPT_MANAGER'];
const AUDIT_ROLES = ['ADMIN', 'MANAGEMENT', 'HR'];
const TOB_ROLES = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'SALES_REP', 'SALES_MANAGER', 'SALES_DIRECTOR'];

export const destinations = [
  { group: '协同办公', path: '/oa', title: 'OA 申请', task: '提交请假、晋升或调薪申请，跟踪审批进度', roles: ANY_ROLE },
  { group: '协同办公', path: '/approval-center', title: '审批中心', task: '筛选待我审批的单据，核对审批链后处理', roles: APPROVAL_ROLES },
  { group: '协同办公', path: '/finance-approvals', title: '财务审批', task: '核对财务单据金额和当前审批节点', roles: FINANCE_ROLES },
  { group: '终端预警', path: '/terminal-warning', title: '终端预警', task: '展开预警行，核对终端、产品和异常依据', roles: TERMINAL_ALL },
  { group: '终端预警', path: '/terminal-ranking', title: '终端客户排名', task: '按机构类型和客户筛选，展开查看明细', roles: TERMINAL_ALL },
  { group: '终端预警', path: '/terminal-sku', title: 'SKU 排名', task: '选择品种，下钻客户与月度流向', roles: TERMINAL_ALL },
  { group: '终端预警', path: '/terminal-review', title: '两票制复核', task: '按风险核对证据，填写复核意见', roles: [...TERMINAL_ALL, 'FINANCE'] },
  { group: '终端预警', path: '/terminal-email', title: '邮件预览', task: '核对通知中的日期、预警摘要和清单', roles: TERMINAL_ALL },
  { group: '销售与绩效', path: '/sales-performance', title: '销售绩效', task: '按期间、大区和代表核对回款与绩效', roles: ['ADMIN', 'MANAGEMENT', 'SALES_*'] },
  { group: '销售与绩效', path: '/sales/tob', title: '客户与订单', task: '检查客户信用，处理订单与退货', roles: TOB_ROLES },
  { group: '财务中心', path: '/finance', title: '财务总览', task: '切换期间，核对收入、成本和净利润', roles: FINANCE_ROLES },
  { group: '财务中心', path: '/finance/ap-reconciliation', title: '应付与对账', task: '匹配三单、核销付款或处理退货红冲', roles: FINANCE_ROLES },
  { group: '财务中心', path: '/finance/budget', title: '费用与预算', task: '查看预算明细、调整建议和审批进度', roles: FINANCE_ROLES },
  { group: '财务中心', path: '/finance/payroll-adjustments', title: '工资调整', task: '发起调薪，追踪审批节点', roles: FINANCE_ROLES },
  { group: '财务中心', path: '/finance/payroll-payments', title: '工资支付', task: '核对明细，生成并跟踪支付批次', roles: FINANCE_ROLES },
  { group: '财务中心', path: '/finance/bonus', title: '绩效奖金', task: '核对月奖与年终奖，申请调整评级', roles: [...FINANCE_ROLES, 'SALES_MANAGER', 'SALES_DIRECTOR'] },
  { group: '供应链', path: '/supply-chain', title: '供应链总览', task: '按库存、采购、生产与召回进入明细', roles: ['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN'] },
  { group: '供应链', path: '/supply-chain/inventory', title: '库存与效期', task: '查批次效期、处理预警和分配出库', roles: ['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN'] },
  { group: '供应链', path: '/supply-chain/procurement', title: '采购与验收', task: '核对入库记录、采购订单和供应商资质', roles: ['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN'] },
  { group: '供应链', path: '/supply-chain/production', title: '生产与质量', task: '查看工单、报工和批次追溯', roles: ['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN'] },
  { group: '供应链', path: '/supply-chain/planning', title: '计划与召回', task: '检查补货建议与召回任务', roles: ['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN'] },
  { group: '基础资料', path: '/master-data', title: '主数据', task: '查客户、供应商、产品与终端映射，核对后维护', roles: FINANCE_ROLES },
  { group: '基础资料', path: '/org', title: '组织与员工', task: '按部门查找员工，打开档案', roles: ANY_ROLE },
  { group: '智能助手', path: '/chat', title: '智能对话', task: '查询经营数据或检索文档，核对引用', roles: ANY_ROLE },
  { group: '智能助手', path: '/kb', title: '知识库', task: '新建知识库或进入文档列表', roles: KNOWLEDGE_ROLES },
  { group: '智能助手', path: '/kb/:kbId/documents', title: '文档管理', task: '上传文档并跟踪解析状态', roles: KNOWLEDGE_ROLES },
  { group: '智能助手', path: '/eval', title: '效果评估', task: '选择知识库，维护题集并对比评估版本', roles: KNOWLEDGE_ROLES },
  { group: '智能助手', path: '/dashboard', title: '用量监控', task: '核对 Token 用量和成本', roles: KNOWLEDGE_ROLES },
  { group: '平台治理', path: '/audit', title: '操作日志', task: '按角色、用户或操作追溯业务记录', roles: AUDIT_ROLES },
  { group: '平台治理', path: '/acceptance', title: '全局验收', task: '筛选失败和需注意的跨模块检查项', roles: ['ADMIN', 'MANAGEMENT'] },
];

export function rolesFor(path: string) {
  return destinations.find(item => item.path === path)?.roles ?? [];
}

export function allows(roles: string[], role: string) {
  const key = role.toUpperCase();
  return roles.some(item => item.endsWith('_*') ? key.startsWith(item.slice(0, -1)) : item === key);
}

export function menuFor(role: string, search = '', permitted?: string[]) {
  const query = search.trim().toLowerCase();
  return destinations.filter(item => !item.path.includes(':') && allows(item.roles, role)
    && (!permitted || permitted.includes(item.path))
    && [item.title, item.group, item.task].some(text => text.toLowerCase().includes(query)));
}
