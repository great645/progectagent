-- V54 PENDING_DIRECT_MANAGER 长度为 22，原 status varchar(20) 无法容纳；扩宽工资调整状态列。
ALTER TABLE fin.payroll_adjustment
    ALTER COLUMN status TYPE VARCHAR(40);
