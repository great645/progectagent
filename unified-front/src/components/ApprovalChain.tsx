import type { ReactNode } from 'react';
import { Descriptions, Drawer, Empty, Steps, Tag } from 'antd';
import type { StepsProps } from 'antd';

export type ChainStatusKey = 'APPROVED' | 'PENDING' | 'REJECTED' | 'SKIPPED' | 'NOT_STARTED' | 'CANCELLED';

export interface ApprovalStep {
  key: string;
  title: string;
  role?: string;
  approver?: string;
  status: ChainStatusKey;
  statusLabel: string;
  time?: string;
  comment?: string;
  current?: boolean;
}

const CHAIN_STATUS_META: Record<
  ChainStatusKey,
  { label: string; color: string; stepStatus: StepsProps['status'] }
> = {
  APPROVED: { label: '已通过', color: 'green', stepStatus: 'finish' },
  PENDING: { label: '审批中', color: 'orange', stepStatus: 'process' },
  REJECTED: { label: '已驳回', color: 'red', stepStatus: 'error' },
  SKIPPED: { label: '跳过', color: 'default', stepStatus: 'wait' },
  NOT_STARTED: { label: '未开始', color: 'default', stepStatus: 'wait' },
  CANCELLED: { label: '已取消', color: 'default', stepStatus: 'wait' },
};

const ROLE_LABELS: Record<string, string> = {
  DIRECT: '直属上级',
  DIRECT_MANAGER: '直属上级',
  DIRECT_LEADER: '直属上级',
  DIRECT_SUPERVISOR: '直属上级',
  DIRECT_SUPERIOR: '直属上级',
  DEPT: '部门主管',
  DEPT_MANAGER: '部门主管',
  DEPARTMENT: '部门主管',
  DEPARTMENT_MANAGER: '部门主管',
  DEPARTMENT_LEADER: '部门主管',
  DEPT_LEADER: '部门主管',
  FINANCE: '财务主管',
  FINANCE_MANAGER: '财务主管',
  FINANCE_LEADER: '财务主管',
  MANAGEMENT: '管理层',
  MANAGEMENT_LAYER: '管理层',
  SHAREHOLDER: '股东会',
  SHAREHOLDER_CEO: '股东会+CEO',
  SHAREHOLDER_AND_CEO: '股东会+CEO',
  CEO: 'CEO',
  VP: 'VP',
  GENERAL_MANAGER: '总经理',
  HR: '人力资源',
  IT: 'IT',
  SALES_MANAGER: '大区/部门负责人',
  SALES_DIRECTOR: '销售总监',
  REGION_MANAGER: '大区负责人',
  REGION: '大区负责人',
  APPLICANT: '申请人',
  LEADER: '负责人',
  MANAGER: '负责人',
};

export function pickValue(obj: any, ...keys: string[]): any {
  if (!obj || typeof obj !== 'object') return undefined;
  for (const key of keys) {
    const value = obj[key];
    if (value !== undefined && value !== null && value !== '') return value;
  }
  return undefined;
}

export function formatTime(value: any): string {
  if (value === null || value === undefined || value === '') return '';
  if (typeof value === 'number') {
    const d = new Date(value);
    return Number.isNaN(d.getTime()) ? String(value) : d.toISOString().replace('T', ' ').slice(0, 19);
  }
  const s = String(value);
  if (!s) return '';
  return s.replace('T', ' ').slice(0, 19);
}

export function translateRole(value: any): string {
  if (value === null || value === undefined || value === '') return '';
  const raw = String(value).trim();
  const upper = raw.toUpperCase();
  if (ROLE_LABELS[upper]) return ROLE_LABELS[upper];
  return raw;
}

function truthy(value: any): boolean {
  if (value === true || value === 1) return true;
  if (typeof value === 'string') return ['TRUE', '1', 'YES', 'Y'].includes(value.trim().toUpperCase());
  return false;
}

function toNumber(value: any): number | undefined {
  if (value === null || value === undefined || value === '') return undefined;
  const n = Number(value);
  return Number.isFinite(n) ? n : undefined;
}

export function normalizeChainStatus(raw: any): ChainStatusKey {
  if (raw === null || raw === undefined || raw === '') return 'NOT_STARTED';
  const s = String(raw).trim().toUpperCase();
  if (/REJECT|DENIED|驳回|拒绝/.test(s)) return 'REJECTED';
  if (/SKIP|跳过|无需/.test(s)) return 'SKIPPED';
  if (/CANCEL|VOID|取消|作废/.test(s)) return 'CANCELLED';
  if (/APPROV|PASS|DONE|FINISH|COMPLETE|AGREE|通过|同意|已批准/.test(s)) return 'APPROVED';
  if (/PENDING|PROCESS|CURRENT|IN_PROGRESS|WAIT_APPROVAL|审批中|待审批|进行中/.test(s)) return 'PENDING';
  return 'NOT_STARTED';
}

export function statusMeta(status: ChainStatusKey) {
  return CHAIN_STATUS_META[status] || CHAIN_STATUS_META.NOT_STARTED;
}

function isRoleCode(value: any): boolean {
  if (value === null || value === undefined) return false;
  return !!ROLE_LABELS[String(value).trim().toUpperCase()];
}

function displayPerson(value: any): string | undefined {
  if (value === null || value === undefined || value === '') return undefined;
  if (isRoleCode(value)) return translateRole(value);
  return String(value);
}

export function getCurrentApprover(row: any): string {
  const status = String(row?.status || '').toUpperCase();
  const value = pickValue(
    row,
    'currentApproverName',
    'current_approver_name',
    'currentApprover',
    'current_approver',
    'approverName',
    'approver_name',
    'approver',
    'currentApproverRole',
    'current_approver_role',
  );
  if (value !== undefined) return translateRole(value);
  if (status === 'PENDING_DIRECT_MANAGER' || status === 'PENDING_DIRECT') {
    return translateRole(pickValue(row, 'directApproverName', 'direct_approver_name')) || '直属上级';
  }
  if (status === 'PENDING_DEPT_MANAGER' || status === 'PENDING_DEPT') {
    return translateRole(pickValue(row, 'deptApproverName', 'dept_approver_name')) || '部门主管';
  }
  if (status === 'PENDING_FINANCE') return '财务主管';
  if (status === 'PENDING_MANAGEMENT') return '管理层';
  if (status === 'PENDING_SHAREHOLDER_CEO') return '股东会+CEO';
  if (status.startsWith('PENDING')) return '当前节点审批人';
  return '';
}

export function getCurrentStepLabel(row: any): string {
  const value = pickValue(
    row,
    'currentStepLabel',
    'current_step_label',
    'stepLabel',
    'step_label',
    'currentStepName',
    'current_step_name',
    'currentStepRole',
    'current_step_role',
    'currentNodeName',
    'current_node_name',
    'currentNode',
    'current_node',
  );
  if (value !== undefined) return translateRole(value);
  const stepNo = toNumber(pickValue(row, 'currentStep', 'current_step'));
  const total = toNumber(pickValue(row, 'totalSteps', 'total_steps'));
  if (stepNo) return total ? `第 ${stepNo}/${total} 步` : `第 ${stepNo} 步`;
  return '';
}

function getStepsArray(row: any): any[] {
  if (!row) return [];
  const candidates = [
    row.steps,
    row.approvalSteps,
    row.approval_steps,
    row.approvalChain,
    row.approval_chain,
    row.chain,
    row.chainSteps,
    row.chain_steps,
    row.approvalHistory,
    row.approval_history,
  ];
  for (const c of candidates) {
    if (Array.isArray(c) && c.length > 0) return c;
  }
  return [];
}

function applicantStep(row: any): ApprovalStep {
  const applicant =
    pickValue(
      row,
      'applicantName',
      'applicant_name',
      'createdByName',
      'created_by_name',
      'applicant',
      'createdBy',
      'created_by',
      'employee_name',
      'submittedByName',
      'submitted_by_name',
      'submittedBy',
      'submitted_by',
    ) || '申请人';
  return {
    key: 'APPLICANT',
    title: '申请人提交',
    approver: String(applicant),
    status: 'APPROVED',
    statusLabel: '已提交',
    time: formatTime(
      pickValue(
        row,
        'submittedAt',
        'submitted_at',
        'createdAt',
        'created_at',
        'appliedAt',
        'applied_at',
        'applyTime',
      ),
    ) || undefined,
  };
}

interface StageDef {
  key: string;
  title: string;
  role?: string;
  approvedBy?: any;
  approvedAt?: any;
  comment?: any;
  /** 该节点已解析到的预期审批人（用于判断前序节点是已通过还是被跳过） */
  assigned?: any;
}

interface RejectedInfo {
  by?: any;
  at?: any;
  reason?: any;
}

function synthesizeStages(
  row: any,
  defs: StageDef[],
  options: { status?: string; currentKey?: string; rejected?: RejectedInfo; pendingIfNoCurrent?: boolean },
): ApprovalStep[] {
  const status = String(options.status || row?.status || '').toUpperCase();
  const finalApproved = ['APPROVED', 'PAID', 'DISPATCHED', 'COMPLETED', 'EFFECTIVE'].includes(status);
  const isRejected = status === 'REJECTED';
  const isCancelled = status === 'CANCELLED';
  const isPending = status.startsWith('PENDING') || status === 'DRAFT';
  const hasApproved = (d: StageDef) => d.approvedBy !== undefined || d.approvedAt !== undefined;
  const hasAssigned = (d: StageDef) =>
    d.assigned !== undefined && d.assigned !== null && String(d.assigned).trim() !== '';

  let currentIdx = options.currentKey ? defs.findIndex((d) => d.key === options.currentKey) : -1;
  if (currentIdx < 0 && (isPending || options.pendingIfNoCurrent)) {
    currentIdx = defs.findIndex((d) => !hasApproved(d));
  }
  let rejectedIdx = -1;
  if (isRejected) {
    rejectedIdx = defs.findIndex((d) => !hasApproved(d));
    if (rejectedIdx < 0) rejectedIdx = defs.length - 1;
  }

  const fallbackApprover = getCurrentApprover(row);
  return defs.map((def, index) => {
    const approved = hasApproved(def);
    let stepStatus: ChainStatusKey;
    if (approved) {
      stepStatus = 'APPROVED';
    } else if (isRejected) {
      if (index === rejectedIdx) stepStatus = 'REJECTED';
      else if (index < rejectedIdx) stepStatus = 'APPROVED';
      else stepStatus = 'NOT_STARTED';
    } else if (finalApproved) {
      stepStatus = 'SKIPPED';
    } else if (isPending || options.pendingIfNoCurrent) {
      if (currentIdx >= 0) {
        if (index < currentIdx) stepStatus = hasAssigned(def) ? 'APPROVED' : 'SKIPPED';
        else if (index === currentIdx) stepStatus = 'PENDING';
        else stepStatus = 'NOT_STARTED';
      } else {
        stepStatus = isCancelled ? 'NOT_STARTED' : 'NOT_STARTED';
      }
    } else if (isCancelled) {
      stepStatus = 'NOT_STARTED';
    } else {
      stepStatus = 'NOT_STARTED';
    }

    const isRejectedStage = isRejected && index === rejectedIdx;
    const isCurrent = stepStatus === 'PENDING' && index === currentIdx;
    const approver =
      displayPerson(def.approvedBy) ||
      (isRejectedStage ? displayPerson(options.rejected?.by) || fallbackApprover || undefined : undefined) ||
      (isCurrent ? fallbackApprover || undefined : undefined) ||
      (approved && !def.approvedBy ? undefined : undefined);
    const time = approved
      ? formatTime(def.approvedAt)
      : isRejectedStage
        ? formatTime(options.rejected?.at)
        : '';
    const comment = isRejectedStage
      ? options.rejected?.reason
        ? String(options.rejected.reason)
        : undefined
      : def.comment
        ? String(def.comment)
        : undefined;

    return {
      key: def.key,
      title: def.title,
      role: def.role,
      approver,
      status: stepStatus,
      statusLabel: statusMeta(stepStatus).label,
      time: time || undefined,
      comment,
      current: isCurrent,
    };
  });
}

function buildFromArray(row: any, rawSteps: any[]): ApprovalStep[] {
  const rowStatus = String(row?.status || '').toUpperCase();
  const rowPending = rowStatus.startsWith('PENDING');
  const rowCurrentStep = toNumber(pickValue(row, 'currentStep', 'current_step'));
  const fallbackApprover = getCurrentApprover(row);
  const fallbackStepLabel = getCurrentStepLabel(row);
  const rowRejected = rowStatus === 'REJECTED';
  const explicitCurrentIndex = rawSteps.findIndex((s) =>
    truthy(pickValue(s, 'current', 'isCurrent', 'is_current', 'active', 'isActive', 'is_active')),
  );
  const hasCurrentInfo = explicitCurrentIndex >= 0 || rowCurrentStep !== undefined;
  const autoCurrentIndex =
    !hasCurrentInfo && rowPending
      ? rawSteps.findIndex((s) => normalizeChainStatus(pickValue(s, 'status')) === 'PENDING')
      : -1;

  const mapped: ApprovalStep[] = rawSteps.map((raw, index) => {
    const stepNo =
      toNumber(pickValue(raw, 'stepNo', 'step_no', 'order', 'seq', 'sequence', 'sort', 'sortNo', 'sort_no')) ??
      index + 1;
    const rawRole = pickValue(raw, 'stepRole', 'step_role', 'role', 'roleCode', 'role_code', 'nodeRole', 'node_role');
    const roleLabel = translateRole(rawRole);
    const rawTitle = pickValue(
      raw,
      'stepName',
      'step_name',
      'nodeName',
      'node_name',
      'nodeLabel',
      'node_label',
      'roleLabel',
      'role_label',
      'roleName',
      'role_name',
      'stepLabel',
      'step_label',
      'title',
      'label',
      'name',
    );
    let title = rawTitle ? String(rawTitle) : roleLabel || `第 ${stepNo} 步`;
    if (rawTitle && rawRole && String(rawTitle).trim().toUpperCase() === String(rawRole).trim().toUpperCase()) {
      title = roleLabel || title;
    }
    if (!rawTitle && !roleLabel && fallbackStepLabel && stepNo === rowCurrentStep) {
      title = fallbackStepLabel;
    }
    const rawApprover = pickValue(
      raw,
      'approverName',
      'approver_name',
      'approver',
      'assigneeName',
      'assignee_name',
      'assignee',
      'userName',
      'user_name',
      'operatorName',
      'operator_name',
      'handlerName',
      'handler_name',
      'approverDisplayName',
    );
    const approver = displayPerson(rawApprover);
    const explicitCurrent = truthy(
      pickValue(raw, 'current', 'isCurrent', 'is_current', 'active', 'isActive', 'is_active'),
    );
    const rawStatus = pickValue(raw, 'status', 'stepStatus', 'step_status', 'state');
    let status: ChainStatusKey;
    if (rawStatus !== undefined) {
      status = normalizeChainStatus(rawStatus);
    } else if (explicitCurrent) {
      status = rowPending ? 'PENDING' : rowRejected ? 'REJECTED' : 'APPROVED';
    } else if (rowCurrentStep) {
      if (stepNo < rowCurrentStep) status = 'APPROVED';
      else if (stepNo === rowCurrentStep) status = rowPending ? 'PENDING' : rowRejected ? 'REJECTED' : 'APPROVED';
      else status = 'NOT_STARTED';
    } else {
      status = 'NOT_STARTED';
    }
    if (explicitCurrent && rowPending && status !== 'REJECTED') status = 'PENDING';
    const current =
      (rowPending && rowCurrentStep !== undefined && stepNo === rowCurrentStep) ||
      explicitCurrent ||
      (autoCurrentIndex >= 0 && index === autoCurrentIndex);
    // 后端 steps 中尚未到达的节点也返回 PENDING，用 current=false 区分“未开始”
    if (status === 'PENDING' && !current) status = 'NOT_STARTED';
    const time = formatTime(
      pickValue(
        raw,
        'decidedAt',
        'decided_at',
        'approvedAt',
        'approved_at',
        'actedAt',
        'acted_at',
        'completedAt',
        'completed_at',
        'time',
        'timestamp',
        'updatedAt',
        'updated_at',
        'createdAt',
        'created_at',
      ),
    );
    const comment = pickValue(raw, 'comment', 'opinion', 'reason', 'remark', 'note');
    return {
      key: `STEP-${stepNo}-${index}`,
      title,
      role: roleLabel && roleLabel !== title ? roleLabel : undefined,
      approver: approver || (current ? fallbackApprover || undefined : undefined),
      status,
      statusLabel: statusMeta(status).label,
      time: time || undefined,
      comment: comment ? String(comment) : undefined,
      current,
    };
  });

  // 仅高亮一个当前节点
  let currentIdx = mapped.findIndex((s) => s.current);
  if (currentIdx < 0 && rowPending) {
    const pendingIdx = mapped.findIndex((s) => s.status === 'PENDING');
    if (pendingIdx >= 0) {
      mapped[pendingIdx] = {
        ...mapped[pendingIdx],
        current: true,
        approver: mapped[pendingIdx].approver || fallbackApprover || undefined,
      };
      currentIdx = pendingIdx;
    }
  }
  return mapped.map((s, i) => {
    const isCurrent = i === currentIdx;
    const label =
      isCurrent && s.status === 'PENDING' ? '审批中' : s.statusLabel;
    return {
      ...s,
      current: isCurrent,
      statusLabel: label,
      approver: s.approver || (isCurrent ? fallbackApprover || undefined : undefined),
    };
  });
}

function buildPayrollChain(row: any): ApprovalStep[] {
  const status = String(row?.status || '').toUpperCase();
  const directBy = pickValue(
    row,
    'directApprovedBy',
    'direct_approved_by',
    'directManagerApprovedBy',
    'direct_manager_approved_by',
    'direct_approver',
  );
  const directAt = pickValue(
    row,
    'directApprovedAt',
    'direct_approved_at',
    'directManagerApprovedAt',
    'direct_manager_approved_at',
  );
  const deptBy = pickValue(
    row,
    'deptApprovedBy',
    'dept_approved_by',
    'deptManagerApprovedBy',
    'dept_manager_approved_by',
    'departmentApprovedBy',
    'department_approved_by',
  );
  const deptAt = pickValue(
    row,
    'deptApprovedAt',
    'dept_approved_at',
    'deptManagerApprovedAt',
    'dept_manager_approved_at',
    'departmentApprovedAt',
    'department_approved_at',
  );
  const financeBy = pickValue(row, 'financeApprovedBy', 'finance_approved_by');
  const financeAt = pickValue(row, 'financeApprovedAt', 'finance_approved_at');
  const managementBy = pickValue(row, 'managementApprovedBy', 'management_approved_by');
  const managementAt = pickValue(row, 'managementApprovedAt', 'management_approved_at');
  const directAssigned = pickValue(row, 'directApproverName', 'direct_approver_name');
  const deptAssigned = pickValue(row, 'deptApproverName', 'dept_approver_name');
  const financeAssigned = pickValue(row, 'financeApproverName', 'finance_approver_name');
  const currentStepLabel = getCurrentStepLabel(row);
  const isNewBackendRow = [
    'currentStepLabel',
    'currentApproverName',
    'directApproverName',
    'deptApproverName',
    'financeApproverName',
  ].some((key) => Object.prototype.hasOwnProperty.call(row || {}, key));
  const directEvidence = directBy !== undefined || directAt !== undefined;
  const deptEvidence = deptBy !== undefined || deptAt !== undefined;
  const legacyFinance =
    status === 'REJECTED' &&
    (financeBy !== undefined || financeAt !== undefined) &&
    !directEvidence &&
    !deptEvidence;
  const hasLegacyManagement =
    managementBy !== undefined ||
    managementAt !== undefined ||
    status === 'PENDING_MANAGEMENT' ||
    legacyFinance;
  const newChain =
    directEvidence ||
    deptEvidence ||
    ['PENDING_DIRECT_MANAGER', 'PENDING_DIRECT', 'PENDING_DEPT_MANAGER'].includes(status) ||
    /直属|部门/.test(currentStepLabel) ||
    (isNewBackendRow && !hasLegacyManagement);

  let currentKey: string | undefined;
  if (status === 'PENDING_DIRECT_MANAGER' || status === 'PENDING_DIRECT') currentKey = 'DIRECT';
  else if (status === 'PENDING_DEPT_MANAGER') currentKey = 'DEPT';
  else if (status === 'PENDING_FINANCE') currentKey = 'FINANCE';
  else if (status === 'PENDING_MANAGEMENT') currentKey = 'MANAGEMENT';

  const defs: StageDef[] = [];
  if (newChain || directBy !== undefined || directAt !== undefined) {
    defs.push({
      key: 'DIRECT',
      title: '直属上级',
      role: '直属上级',
      approvedBy: directBy,
      approvedAt: directAt,
      assigned: directAssigned,
    });
  }
  if (newChain || deptBy !== undefined || deptAt !== undefined) {
    defs.push({
      key: 'DEPT',
      title: '部门主管',
      role: '部门主管',
      approvedBy: deptBy,
      approvedAt: deptAt,
      assigned: deptAssigned,
    });
  }
  defs.push({
    key: 'FINANCE',
    title: '财务主管',
    role: '财务主管',
    approvedBy: financeBy,
    approvedAt: financeAt,
    assigned: financeAssigned,
  });
  const includeManagement = !newChain || hasLegacyManagement;
  if (includeManagement) {
    defs.push({ key: 'MANAGEMENT', title: '管理层', role: '管理层', approvedBy: managementBy, approvedAt: managementAt });
  }

  const rejected = {
    by: pickValue(row, 'rejectedBy', 'rejected_by', 'rejectedByName', 'rejected_by_name'),
    at: pickValue(row, 'rejectedAt', 'rejected_at'),
    reason: pickValue(row, 'rejectReason', 'reject_reason'),
  };

  const steps = synthesizeStages(row, defs, {
    status,
    currentKey,
    rejected,
    pendingIfNoCurrent: status === 'DRAFT' || status === 'PENDING',
  });
  return [applicantStep(row), ...steps];
}

function buildRatingChain(row: any): ApprovalStep[] {
  const status = String(row?.status || '').toUpperCase();
  let currentKey: string | undefined;
  if (status === 'PENDING_DEPT' || status === 'PENDING_DEPT_MANAGER') currentKey = 'DEPT';
  else if (status === 'PENDING_FINANCE') currentKey = 'FINANCE';

  const defs: StageDef[] = [
    {
      key: 'DEPT',
      title: '部门/大区负责人',
      role: '部门/大区负责人',
      approvedBy: pickValue(row, 'deptApprovedBy', 'dept_approved_by', 'deptApproverName', 'dept_approver_name'),
      approvedAt: pickValue(row, 'deptApprovedAt', 'dept_approved_at'),
    },
    {
      key: 'FINANCE',
      title: '财务主管',
      role: '财务主管',
      approvedBy: pickValue(row, 'financeApprovedBy', 'finance_approved_by', 'financeApproverName', 'finance_approver_name'),
      approvedAt: pickValue(row, 'financeApprovedAt', 'finance_approved_at'),
    },
  ];
  const rejected = {
    by: pickValue(row, 'rejectedBy', 'rejected_by', 'rejectedByName', 'rejected_by_name'),
    at: pickValue(row, 'rejectedAt', 'rejected_at'),
    reason: pickValue(row, 'rejectReason', 'reject_reason'),
  };
  const stages = synthesizeStages(row, defs, { status, currentKey, rejected });
  const finalApproved = status === 'APPROVED';
  const financeAt = pickValue(row, 'financeApprovedAt', 'finance_approved_at');
  const financeBy = pickValue(row, 'financeApprovedBy', 'finance_approved_by', 'financeApproverName', 'finance_approver_name');
  const effective: ApprovalStep = {
    key: 'EFFECTIVE',
    title: '评级生效',
    role: '生效',
    approver: finalApproved ? displayPerson(financeBy) || '系统' : undefined,
    status: finalApproved ? 'APPROVED' : 'NOT_STARTED',
    statusLabel: finalApproved ? '已生效' : '未开始',
    time: finalApproved ? formatTime(financeAt) || undefined : undefined,
  };
  return [applicantStep(row), ...stages, effective];
}

function buildAnnualChain(row: any): ApprovalStep[] {
  const status = String(row?.status || '').toUpperCase();
  let currentKey: string | undefined;
  if (status === 'PENDING_DEPT' || status === 'PENDING_DEPT_MANAGER') currentKey = 'DEPT';
  else if (status === 'PENDING_FINANCE') currentKey = 'FINANCE';
  else if (status === 'PENDING_MANAGEMENT') currentKey = 'MANAGEMENT';
  const defs: StageDef[] = [
    {
      key: 'DEPT',
      title: '部门主管',
      role: '部门主管',
      approvedBy: pickValue(row, 'deptApprovedBy', 'dept_approved_by'),
      approvedAt: pickValue(row, 'deptApprovedAt', 'dept_approved_at'),
    },
    {
      key: 'FINANCE',
      title: '财务主管',
      role: '财务主管',
      approvedBy: pickValue(row, 'financeApprovedBy', 'finance_approved_by'),
      approvedAt: pickValue(row, 'financeApprovedAt', 'finance_approved_at'),
    },
    {
      key: 'MANAGEMENT',
      title: '管理层',
      role: '管理层',
      approvedBy: pickValue(row, 'managementApprovedBy', 'management_approved_by'),
      approvedAt: pickValue(row, 'managementApprovedAt', 'management_approved_at'),
    },
  ];
  const rejected = {
    by: pickValue(row, 'rejectedBy', 'rejected_by'),
    at: pickValue(row, 'rejectedAt', 'rejected_at'),
    reason: pickValue(row, 'rejectReason', 'reject_reason'),
  };
  return [applicantStep(row), ...synthesizeStages(row, defs, { status, currentKey, rejected })];
}

function buildBudgetChain(row: any): ApprovalStep[] {
  const status = String(row?.status || '').toUpperCase();
  let currentKey: string | undefined;
  if (status === 'PENDING_FINANCE') currentKey = 'FINANCE';
  else if (status === 'PENDING_MANAGEMENT') currentKey = 'MANAGEMENT';
  else if (status === 'PENDING_SHAREHOLDER_CEO') currentKey = 'SHAREHOLDER_CEO';
  const defs: StageDef[] = [
    {
      key: 'FINANCE',
      title: '财务主管',
      role: '财务主管',
      approvedBy: pickValue(row, 'financeApprovedBy', 'finance_approved_by'),
      approvedAt: pickValue(row, 'financeApprovedAt', 'finance_approved_at'),
    },
    {
      key: 'MANAGEMENT',
      title: '管理层',
      role: '管理层',
      approvedBy: pickValue(row, 'managementApprovedBy', 'management_approved_by'),
      approvedAt: pickValue(row, 'managementApprovedAt', 'management_approved_at'),
    },
    {
      key: 'SHAREHOLDER_CEO',
      title: '股东会+CEO',
      role: '股东会+CEO',
      approvedBy: pickValue(row, 'shareholderCeoApprovedBy', 'shareholder_ceo_approved_by'),
      approvedAt: pickValue(row, 'shareholderCeoApprovedAt', 'shareholder_ceo_approved_at'),
    },
  ];
  const rejected = {
    by: pickValue(row, 'rejectedBy', 'rejected_by'),
    at: pickValue(row, 'rejectedAt', 'rejected_at'),
    reason: pickValue(row, 'rejectReason', 'reject_reason'),
  };
  return [applicantStep(row), ...synthesizeStages(row, defs, { status, currentKey, rejected })];
}

function buildBatchChain(row: any): ApprovalStep[] {
  const status = String(row?.status || '').toUpperCase();
  let currentKey: string | undefined;
  if (status === 'DRAFT') currentKey = 'SUBMIT';
  else if (status === 'PENDING_FINANCE') currentKey = 'FINANCE';
  else if (status === 'APPROVED') currentKey = 'DISPATCH';
  else if (status === 'DISPATCHED') currentKey = 'PAID';

  const defs: StageDef[] = [
    {
      key: 'SUBMIT',
      title: '提交财务审核',
      role: '批次提交',
      approvedBy: pickValue(row, 'submittedBy', 'submitted_by'),
      approvedAt: pickValue(row, 'submittedAt', 'submitted_at'),
    },
    {
      key: 'FINANCE',
      title: '财务审核',
      role: '财务主管',
      approvedBy: pickValue(row, 'financeApprovedBy', 'finance_approved_by'),
      approvedAt: pickValue(row, 'financeApprovedAt', 'finance_approved_at'),
    },
    {
      key: 'DISPATCH',
      title: '投送财会',
      role: '财务',
      approvedBy: pickValue(row, 'dispatchedBy', 'dispatched_by'),
      approvedAt: pickValue(row, 'dispatchedAt', 'dispatched_at'),
    },
    {
      key: 'PAID',
      title: '标记已发',
      role: '财务',
      approvedBy: pickValue(row, 'paidBy', 'paid_by'),
      approvedAt: pickValue(row, 'paidAt', 'paid_at'),
    },
  ];
  const rejected = {
    by: pickValue(row, 'rejectedBy', 'rejected_by'),
    at: pickValue(row, 'rejectedAt', 'rejected_at'),
    reason: pickValue(row, 'rejectReason', 'reject_reason'),
  };
  const statusOverride = status === 'FAILED' ? 'REJECTED' : status;
  return [
    ...synthesizeStages(row, defs, {
      status: statusOverride,
      currentKey,
      rejected:
        status === 'FAILED'
          ? {
              by: pickValue(row, 'failedBy', 'failed_by'),
              at: pickValue(row, 'failedAt', 'failed_at'),
              reason: pickValue(row, 'failedReason', 'failed_reason'),
            }
          : rejected,
    }),
  ];
}

function buildSimpleChain(row: any): ApprovalStep[] {
  const status = String(row?.status || '').toUpperCase();
  const finalApproved = ['APPROVED', 'DISPATCHED', 'PAID', 'COMPLETED'].includes(status);
  const isRejected = status === 'REJECTED';
  const isPending = status.startsWith('PENDING') || status === 'DRAFT';
  const stageStatus: ChainStatusKey = isRejected
    ? 'REJECTED'
    : isPending
      ? 'PENDING'
      : finalApproved
        ? 'APPROVED'
        : status === 'CANCELLED'
          ? 'CANCELLED'
          : 'NOT_STARTED';
  const stepLabel = getCurrentStepLabel(row) || '当前审批节点';
  const approver = getCurrentApprover(row) || '待分配';
  const timeRaw = pickValue(
    row,
    'approvedAt',
    'approved_at',
    'decidedAt',
    'decided_at',
    'finishedAt',
    'finished_at',
    'updatedAt',
    'updated_at',
  );
  const comment = pickValue(row, 'info', 'rejectReason', 'reject_reason', 'comment', 'opinion');
  return [
    applicantStep(row),
    {
      key: 'CURRENT',
      title: stepLabel,
      role: stepLabel,
      approver: approver === '待分配' && !isPending ? undefined : approver,
      status: stageStatus,
      statusLabel: statusMeta(stageStatus).label,
      time: formatTime(timeRaw) || undefined,
      comment: comment ? String(comment) : undefined,
      current: stageStatus === 'PENDING',
    },
  ];
}

/**
 * 统一还原一条审批事件的完整链：申请人提交 → 各审批节点。
 * 优先使用后端返回的 steps/approvalChain 数组；老接口缺少 steps 时按既有字段合成兼容链。
 */
export function buildApprovalChain(row: any, options?: { source?: string }): ApprovalStep[] {
  if (!row) return [];
  const stepsArray = getStepsArray(row);
  if (stepsArray.length > 0) return [applicantStep(row), ...buildFromArray(row, stepsArray)];

  let source = String(options?.source ?? row?.source ?? '').trim().toUpperCase();
  if (!source) {
    if (row?.adjustment_no || row?.direct_approved_by) source = 'PAYROLL';
    else if (row?.new_grade || row?.old_grade) source = 'RATING';
    else if (row?.year != null && row?.annual_grade) source = 'ANNUAL_BONUS';
    else if (row?.budget_year != null) source = 'BUDGET';
    else if (row?.request_no) source = 'OA';
    else if (row?.batch_no) source = 'PAYROLL_BATCH';
  }
  if (source === 'PAYROLL_ADJUSTMENT' || source === 'PAYROLL_ADJ') source = 'PAYROLL';
  if (source === 'ANNUAL' || source === 'ANNUAL_BONUS_APPROVAL') source = 'ANNUAL_BONUS';
  if (source === 'APPROVAL' || source === 'BUSINESS') source = 'GENERIC';

  switch (source) {
    case 'PAYROLL':
      return buildPayrollChain(row);
    case 'RATING':
    case 'PERFORMANCE':
      return buildRatingChain(row);
    case 'ANNUAL_BONUS':
      return buildAnnualChain(row);
    case 'BUDGET':
      return buildBudgetChain(row);
    case 'PAYROLL_BATCH':
      return buildBatchChain(row);
    case 'EXPENSE':
    case 'OA':
    case 'GENERIC':
    default:
      return buildSimpleChain(row);
  }
}

export function ApprovalChain({ steps, compact = false }: { steps: ApprovalStep[]; compact?: boolean }) {
  if (!steps || steps.length === 0) {
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无审批链数据" />;
  }
  const items: StepsProps['items'] = steps.map((step, index) => {
    const meta = statusMeta(step.status);
    return {
      key: step.key || `${index}-${step.title}`,
      status: meta.stepStatus,
      title: (
        <div
          className={`flex flex-wrap items-center gap-2 ${
            step.current ? 'rounded border border-blue-300 bg-blue-50 px-2 py-1' : ''
          } ${compact ? 'text-xs' : 'text-sm'}`}
        >
          <span className="font-medium text-slate-800">{step.title}</span>
          {step.role && step.role !== step.title && (
            <span className="text-slate-500">{step.role}</span>
          )}
          {step.approver && <span className="text-slate-600">审批人：{step.approver}</span>}
          {step.current && (
            <Tag color="processing" className="!m-0">
              当前节点
            </Tag>
          )}
          <Tag color={meta.color} className="!m-0">
            {step.statusLabel || meta.label}
          </Tag>
        </div>
      ),
      description: (
        <div className={`${compact ? 'text-[11px]' : 'text-xs'} leading-5 text-slate-500`}>
          {step.time && <span>时间：{step.time}</span>}
          {step.comment && <span className={step.time ? 'ml-3' : ''}>意见：{step.comment}</span>}
          {!step.time && !step.comment && <span>—</span>}
        </div>
      ),
    };
  });
  return <Steps direction="vertical" size="small" className="!mt-1" items={items} />;
}

export function ApprovalChainDrawer({
  open,
  onClose,
  title,
  steps,
  summary,
  extra,
}: {
  open: boolean;
  onClose: () => void;
  title?: ReactNode;
  steps: ApprovalStep[];
  summary?: { label: string; value: ReactNode }[];
  extra?: ReactNode;
}) {
  return (
    <Drawer
      title={title || '审批链'}
      open={open}
      onClose={onClose}
      width={620}
      destroyOnClose
    >
      {summary && summary.length > 0 && (
        <Descriptions size="small" bordered column={2} className="!mb-4">
          {summary.map((item) => (
            <Descriptions.Item key={item.label} label={item.label}>
              {item.value}
            </Descriptions.Item>
          ))}
        </Descriptions>
      )}
      {extra}
      <ApprovalChain steps={steps} />
    </Drawer>
  );
}
