package com.jiangwei.platform.enterprise;

import com.jiangwei.platform.enterprise.entity.*;
import com.jiangwei.platform.enterprise.repository.*;
import com.jiangwei.salesAgent.entity.Product;
import com.jiangwei.salesAgent.entity.SalesOrder;
import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.entity.SalesTarget;
import com.jiangwei.salesAgent.repository.*;
import com.jiangwei.salesAgent.service.SalesQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EnterpriseDashboardService {

    private final ProductRepository productRepository;
    private final SalesOrderRepository salesOrderRepository;
    private final SalesTargetRepository salesTargetRepository;
    private final SalesRegionRepository salesRegionRepository;
    private final SalesRepRepository salesRepRepository;
    private final SalesQueryService salesQueryService;

    private final MdCustomerRepository customerRepository;
    private final MdSupplierRepository supplierRepository;
    private final MdWarehouseRepository warehouseRepository;
    private final MdDepartmentRepository departmentRepository;

    private final FinInvoiceRepository invoiceRepository;
    private final FinExpenseRepository expenseRepository;
    private final FinBudgetRepository budgetRepository;

    private final ScInventoryRepository inventoryRepository;
    private final ScPurchaseOrderRepository purchaseOrderRepository;
    private final BizApprovalRepository approvalRepository;

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

    // ==================== master data ====================

    public Map<String, Object> masterDataSummary() {
        List<Product> drugs = productRepository.findAll();
        List<MdCustomer> customers = customerRepository.findAll();
        List<MdSupplier> suppliers = supplierRepository.findAll();
        List<MdWarehouse> warehouses = warehouseRepository.findAll();
        List<MdDepartment> departments = departmentRepository.findAll();

        long drugComplete = drugs.stream()
                .filter(d -> notBlank(d.getGenericName()) && notBlank(d.getSpecification())
                        && notBlank(d.getManufacturer()) && d.getShelfLifeMonths() != null)
                .count();
        long customerComplete = customers.stream()
                .filter(c -> c.getCreditLimit() != null && c.getPaymentTermsDays() != null)
                .count();
        long supplierComplete = suppliers.stream()
                .filter(s -> s.getRating() != null && notBlank(s.getContact()))
                .count();
        long quality = Math.round(
                (drugComplete * 100.0 / Math.max(1, drugs.size())
                        + customerComplete * 100.0 / Math.max(1, customers.size())
                        + supplierComplete * 100.0 / Math.max(1, suppliers.size())) / 3.0);

        return linkedMap(
                "counts", linkedMap(
                        "drugs", drugs.size(),
                        "customers", customers.size(),
                        "suppliers", suppliers.size(),
                        "warehouses", warehouses.size(),
                        "departments", departments.size()),
                "qualityScore", quality,
                "qualityDetail", linkedMap(
                        "drugsComplete", drugComplete,
                        "customersComplete", customerComplete,
                        "suppliersComplete", supplierComplete),
                "drugs", drugs.stream().map(this::drugView).toList(),
                "customers", customers,
                "suppliers", suppliers,
                "warehouses", warehouses,
                "departments", departments);
    }

    public List<Map<String, Object>> customers() {
        return customerRepository.findAllByOrderByIdAsc().stream()
                .map(c -> linkedMap("id", c.getId(), "code", c.getCode(), "name", c.getName(),
                        "type", c.getType(), "region", c.getRegion(), "creditLimit", c.getCreditLimit(),
                        "paymentTermsDays", c.getPaymentTermsDays(), "contact", c.getContact(),
                        "phone", c.getPhone(), "status", c.getStatus()))
                .toList();
    }

    public List<Map<String, Object>> suppliers() {
        return supplierRepository.findAllByOrderByIdAsc().stream()
                .map(s -> linkedMap("id", s.getId(), "code", s.getCode(), "name", s.getName(),
                        "type", s.getType(), "contact", s.getContact(), "phone", s.getPhone(),
                        "rating", s.getRating(), "status", s.getStatus()))
                .toList();
    }

    public List<Map<String, Object>> warehouses() {
        return warehouseRepository.findAllByOrderByIdAsc().stream()
                .map(w -> linkedMap("id", w.getId(), "code", w.getCode(), "name", w.getName(),
                        "location", w.getLocation(), "type", w.getType(), "capacity", w.getCapacity(),
                        "status", w.getStatus()))
                .toList();
    }

    public List<Map<String, Object>> departments() {
        return departmentRepository.findAllByOrderByIdAsc().stream()
                .map(d -> linkedMap("id", d.getId(), "code", d.getCode(), "name", d.getName(),
                        "type", d.getType(), "manager", d.getManager(), "costCenter", d.getCostCenter(),
                        "headcount", d.getHeadcount()))
                .toList();
    }

    // ==================== finance ====================

    public Map<String, Object> financeOverview() {
        List<FinInvoice> invoices = invoiceRepository.findAllByOrderByIssueDateDesc();
        List<FinExpense> expenses = expenseRepository.findAllByOrderByExpenseDateDesc();
        List<FinBudget> budgets = budgetRepository.findByPeriodMonthOrderByDepartmentCodeAsc(LocalDate.of(2026, 5, 1));

        BigDecimal revenue = invoices.stream().map(FinInvoice::getAmount).map(EnterpriseDashboardService::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal collected = invoices.stream().map(FinInvoice::getPaidAmount).map(EnterpriseDashboardService::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal ar = invoices.stream()
                .map(i -> nonNull(i.getAmount()).subtract(nonNull(i.getPaidAmount())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<FinInvoice> overdue = invoices.stream()
                .filter(i -> nonNull(i.getAmount()).compareTo(nonNull(i.getPaidAmount())) > 0)
                .filter(i -> i.getDueDate().isBefore(TODAY)).toList();
        BigDecimal overdueAmount = overdue.stream()
                .map(i -> nonNull(i.getAmount()).subtract(nonNull(i.getPaidAmount())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal expense = expenses.stream().map(FinExpense::getAmount).map(EnterpriseDashboardService::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal budget = budgets.stream().map(FinBudget::getBudgetAmount).map(EnterpriseDashboardService::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal mayExpense = expenses.stream()
                .filter(e -> YearMonth.from(e.getExpenseDate()).equals(YearMonth.of(2026, 5)))
                .map(FinExpense::getAmount).map(EnterpriseDashboardService::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal sales = BigDecimal.ZERO;
        BigDecimal profit = BigDecimal.ZERO;
        for (SalesOrder o : salesOrderRepository.findAll()) {
            if ("COMPLETED".equals(o.getStatus())) {
                sales = sales.add(nonNull(o.getAmount()));
                profit = profit.add(nonNull(o.getProfit()));
            }
        }

        return linkedMap(
                "metrics", linkedMap(
                        "revenue", revenue,
                        "collected", collected,
                        "receivable", ar,
                        "overdueAmount", overdueAmount,
                        "overdueCount", overdue.size(),
                        "collectionRate", ratio(collected, revenue),
                        "expense", expense,
                        "budget", budget,
                        "budgetExecution", ratio(mayExpense, budget),
                        "grossMargin", ratio(profit, sales)),
                "trend", financeTrend(invoices, expenses),
                "aging", aging(invoices),
                "expenseByCategory", expenseByCategory(expenses),
                "recentInvoices", invoices.stream().limit(8).map(this::invoiceView).toList(),
                "recentExpenses", expenses.stream().limit(8).map(this::expenseView).toList(),
                "budgets", budgets.stream().map(b -> linkedMap("departmentCode", b.getDepartmentCode(),
                        "category", b.getCategory(), "budgetAmount", b.getBudgetAmount())).toList());
    }

    public List<Map<String, Object>> invoiceRows() {
        return invoiceRepository.findAllByOrderByIssueDateDesc().stream().map(this::invoiceView).toList();
    }

    public List<Map<String, Object>> expenseRows() {
        return expenseRepository.findAllByOrderByExpenseDateDesc().stream().map(this::expenseView).toList();
    }

    // ==================== supply chain ====================

    public Map<String, Object> supplyOverview() {
        List<ScInventory> inventory = inventoryRepository.findAllByOrderByExpiryDateAsc();
        List<ScPurchaseOrder> pos = purchaseOrderRepository.findAllByOrderByOrderDateDesc();
        Map<Long, Product> drugs = productMap();
        Map<Long, MdWarehouse> warehouses = warehouseMap();
        Map<Long, MdSupplier> suppliers = supplierMap();

        BigDecimal inventoryValue = inventory.stream()
                .map(i -> nonNull(i.getUnitCost()).multiply(BigDecimal.valueOf(i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<ScInventory> nearExpiry = inventory.stream()
                .filter(i -> !i.getExpiryDate().isBefore(TODAY)
                        && ChronoUnit.DAYS.between(TODAY, i.getExpiryDate()) <= 90).toList();
        List<ScInventory> expired = inventory.stream().filter(i -> i.getExpiryDate().isBefore(TODAY)).toList();
        BigDecimal nearExpiryValue = nearExpiry.stream()
                .map(i -> nonNull(i.getUnitCost()).multiply(BigDecimal.valueOf(i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Map<Long, Integer> stockByDrug = inventory.stream()
                .filter(i -> !i.getExpiryDate().isBefore(TODAY))
                .collect(Collectors.groupingBy(ScInventory::getDrugId, Collectors.summingInt(ScInventory::getQuantity)));
        List<Map<String, Object>> lowStock = stockByDrug.entrySet().stream()
                .filter(e -> e.getValue() < 3000)
                .sorted(Map.Entry.comparingByValue())
                .map(e -> linkedMap("drugId", e.getKey(),
                        "drugName", drugs.containsKey(e.getKey()) ? drugs.get(e.getKey()).getName() : "药品#" + e.getKey(),
                        "quantity", e.getValue(), "threshold", 3000))
                .toList();

        Map<Long, BigDecimal> warehouseValue = new LinkedHashMap<>();
        for (ScInventory i : inventory) {
            BigDecimal v = nonNull(i.getUnitCost()).multiply(BigDecimal.valueOf(i.getQuantity()));
            warehouseValue.merge(i.getWarehouseId(), v, BigDecimal::add);
        }
        List<Map<String, Object>> warehouseDistribution = warehouseValue.entrySet().stream()
                .map(e -> linkedMap("warehouse", warehouses.containsKey(e.getKey())
                                ? warehouses.get(e.getKey()).getName() : "仓库#" + e.getKey(),
                        "value", e.getValue()))
                .toList();

        long openPo = pos.stream().filter(p -> !"RECEIVED".equals(p.getStatus())
                && !"CANCELLED".equals(p.getStatus())).count();
        BigDecimal ratingSum = suppliers.values().stream().map(MdSupplier::getRating)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        long rated = suppliers.values().stream().filter(s -> s.getRating() != null).count();

        return linkedMap(
                "metrics", linkedMap(
                        "inventoryValue", inventoryValue,
                        "nearExpiryCount", nearExpiry.size(),
                        "nearExpiryValue", nearExpiryValue,
                        "expiredCount", expired.size(),
                        "lowStockCount", lowStock.size(),
                        "openPurchaseOrders", openPo,
                        "supplierRating", rated == 0 ? BigDecimal.ZERO
                                : ratingSum.divide(BigDecimal.valueOf(rated), 1, RoundingMode.HALF_UP)),
                "warehouseDistribution", warehouseDistribution,
                "expiryBuckets", expiryBuckets(inventory),
                "lowStock", lowStock,
                "recentPurchaseOrders", pos.stream().limit(8).map(p -> poView(p, drugs, suppliers)).toList(),
                "suppliers", suppliers.values().stream().map(s -> linkedMap(
                        "name", s.getName(), "type", s.getType(), "rating", s.getRating(),
                        "status", s.getStatus())).toList());
    }

    public List<Map<String, Object>> inventoryRows() {
        Map<Long, Product> drugs = productMap();
        Map<Long, MdWarehouse> warehouses = warehouseMap();
        return inventoryRepository.findAllByOrderByExpiryDateAsc().stream()
                .map(i -> linkedMap("id", i.getId(),
                        "warehouse", warehouses.containsKey(i.getWarehouseId())
                                ? warehouses.get(i.getWarehouseId()).getName() : "仓库#" + i.getWarehouseId(),
                        "drugName", drugs.containsKey(i.getDrugId())
                                ? drugs.get(i.getDrugId()).getName() : "药品#" + i.getDrugId(),
                        "batchNo", i.getBatchNo(), "quantity", i.getQuantity(),
                        "unitCost", i.getUnitCost(), "expiryDate", i.getExpiryDate(),
                        "daysToExpiry", ChronoUnit.DAYS.between(TODAY, i.getExpiryDate()),
                        "status", i.getStatus()))
                .toList();
    }

    public List<Map<String, Object>> purchaseOrderRows() {
        Map<Long, Product> drugs = productMap();
        Map<Long, MdSupplier> suppliers = supplierMap();
        return purchaseOrderRepository.findAllByOrderByOrderDateDesc().stream()
                .map(p -> poView(p, drugs, suppliers)).toList();
    }

    // ==================== management ====================

    public Map<String, Object> managementOverview() {
        Map<String, Object> finance = financeOverview();
        Map<String, Object> supply = supplyOverview();

        List<SalesOrder> mayOrders = salesOrderRepository.findAll().stream()
                .filter(o -> o.getOrderDate() != null && YearMonth.from(o.getOrderDate()).equals(YearMonth.of(2026, 5)))
                .filter(o -> "COMPLETED".equals(o.getStatus())).toList();
        BigDecimal maySales = mayOrders.stream().map(SalesOrder::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal mayTarget = salesTargetRepository
                .findByTargetMonthBetween(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 1))
                .stream().map(SalesTarget::getTargetAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal achievement = ratio(maySales, mayTarget);

        List<BizApproval> approvals = approvalRepository.findAllByOrderBySubmittedAtDesc();
        long pending = approvals.stream().filter(a -> "PENDING".equals(a.getStatus())).count();

        @SuppressWarnings("unchecked")
        Map<String, Object> finMetrics = (Map<String, Object>) finance.get("metrics");
        @SuppressWarnings("unchecked")
        Map<String, Object> scMetrics = (Map<String, Object>) supply.get("metrics");

        List<Map<String, Object>> risks = new ArrayList<>();
        BigDecimal overdue = (BigDecimal) finMetrics.get("overdueAmount");
        if (overdue != null && overdue.compareTo(BigDecimal.ZERO) > 0) {
            risks.add(risk("HIGH", "应收账款逾期",
                    "当前逾期应收 ¥" + overdue.toPlainString() + "，需要财务和销售联合催收"));
        }
        Number nearExpiry = (Number) scMetrics.get("nearExpiryCount");
        if (nearExpiry != null && nearExpiry.intValue() > 0) {
            risks.add(risk("HIGH", "近效期库存",
                    nearExpiry.intValue() + " 个批次将在 90 天内到期，需要制定促销或调拨方案"));
        }
        Number lowStock = (Number) scMetrics.get("lowStockCount");
        if (lowStock != null && lowStock.intValue() > 0) {
            risks.add(risk("MEDIUM", "低库存药品",
                    lowStock.intValue() + " 个药品低于安全库存，需要补货"));
        }
        if (achievement.compareTo(BigDecimal.valueOf(90)) < 0) {
            risks.add(risk("MEDIUM", "销售目标缺口",
                    "2026 年 5 月目标达成率 " + achievement + "%，低于 90% 预警线"));
        }
        if (pending > 0) {
            risks.add(risk("MEDIUM", "待审批事项", pending + " 个审批待处理"));
        }

        return linkedMap(
                "metrics", linkedMap(
                        "revenue", finMetrics.get("revenue"),
                        "receivable", finMetrics.get("receivable"),
                        "overdueAmount", overdue,
                        "maySales", maySales,
                        "mayTarget", mayTarget,
                        "achievement", achievement,
                        "inventoryValue", scMetrics.get("inventoryValue"),
                        "nearExpiryCount", nearExpiry,
                        "pendingApprovals", pending,
                        "supplierRating", scMetrics.get("supplierRating")),
                "risks", risks,
                "approvals", approvals.stream().limit(8).map(this::approvalView).toList(),
                "financeTrend", finance.get("trend"),
                "warehouseDistribution", supply.get("warehouseDistribution"),
                "expenseByCategory", finance.get("expenseByCategory"));
    }

    public List<Map<String, Object>> approvals() {
        return approvalRepository.findAllByOrderBySubmittedAtDesc().stream().map(this::approvalView).toList();
    }

    // ==================== sales ====================

    public Map<String, Object> salesOverview(LocalDate start, LocalDate end) {
        String role = EnterpriseAccess.currentRole();
        List<SalesOrder> orders;
        if (role.startsWith("SALES_")) {
            orders = salesQueryService.queryOrders(null, null, start, end);
        } else {
            orders = salesOrderRepository.findAll().stream()
                    .filter(o -> o.getOrderDate() != null
                            && !o.getOrderDate().isBefore(start) && !o.getOrderDate().isAfter(end))
                    .toList();
        }

        List<SalesOrder> valid = orders.stream()
                .filter(o -> "COMPLETED".equals(o.getStatus()) || "REFUNDED".equals(o.getStatus())).toList();
        List<SalesOrder> completed = valid.stream().filter(o -> "COMPLETED".equals(o.getStatus())).toList();
        long refunded = valid.stream().filter(o -> "REFUNDED".equals(o.getStatus())).count();

        BigDecimal sales = completed.stream().map(SalesOrder::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal profit = completed.stream().map(SalesOrder::getProfit)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal target = salesTargetRepository.findByTargetMonthBetween(
                        start.withDayOfMonth(1), end.withDayOfMonth(1))
                .stream().map(SalesTarget::getTargetAmount).reduce(BigDecimal.ZERO, BigDecimal::add);

        Map<Long, Product> drugs = productMap();
        Map<Long, String> regions = salesRegionRepository.findAll().stream()
                .collect(Collectors.toMap(r -> r.getId(), r -> r.getName()));
        Map<Long, String> reps = salesRepRepository.findAll().stream()
                .collect(Collectors.toMap(SalesRep::getId, SalesRep::getName));

        Map<Long, BigDecimal> regionAmount = completed.stream()
                .collect(Collectors.groupingBy(SalesOrder::getRegionId,
                        Collectors.reducing(BigDecimal.ZERO, SalesOrder::getAmount, BigDecimal::add)));
        List<Map<String, Object>> regionDistribution = regionAmount.entrySet().stream()
                .sorted(Map.Entry.<Long, BigDecimal>comparingByValue().reversed())
                .map(e -> linkedMap("region", regions.getOrDefault(e.getKey(), "大区#" + e.getKey()),
                        "amount", e.getValue())).toList();

        Map<Long, BigDecimal> productAmount = completed.stream()
                .collect(Collectors.groupingBy(SalesOrder::getProductId,
                        Collectors.reducing(BigDecimal.ZERO, SalesOrder::getAmount, BigDecimal::add)));
        List<Map<String, Object>> topProducts = productAmount.entrySet().stream()
                .sorted(Map.Entry.<Long, BigDecimal>comparingByValue().reversed())
                .limit(8)
                .map(e -> linkedMap("name", drugs.containsKey(e.getKey())
                                ? drugs.get(e.getKey()).getName() : "药品#" + e.getKey(),
                        "category", drugs.containsKey(e.getKey()) ? drugs.get(e.getKey()).getCategory() : "",
                        "amount", e.getValue()))
                .toList();

        Map<Long, BigDecimal> repAmount = completed.stream()
                .collect(Collectors.groupingBy(SalesOrder::getRepId,
                        Collectors.reducing(BigDecimal.ZERO, SalesOrder::getAmount, BigDecimal::add)));
        List<Map<String, Object>> topReps = repAmount.entrySet().stream()
                .sorted(Map.Entry.<Long, BigDecimal>comparingByValue().reversed())
                .limit(6)
                .map(e -> linkedMap("name", reps.getOrDefault(e.getKey(), "销售员#" + e.getKey()),
                        "amount", e.getValue())).toList();

        Map<YearMonth, List<SalesOrder>> byMonth = completed.stream()
                .collect(Collectors.groupingBy(o -> YearMonth.from(o.getOrderDate())));
        List<Map<String, Object>> trend = byMonth.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> linkedMap("month", e.getKey().toString(),
                        "amount", e.getValue().stream().map(SalesOrder::getAmount)
                                .reduce(BigDecimal.ZERO, BigDecimal::add),
                        "orders", e.getValue().size()))
                .toList();

        List<Map<String, Object>> recent = orders.stream()
                .sorted(Comparator.comparing(SalesOrder::getOrderDate).reversed())
                .limit(10)
                .map(o -> linkedMap("orderNo", o.getOrderNo(), "date", o.getOrderDate(),
                        "customer", o.getCustomerName(),
                        "drugName", drugs.containsKey(o.getProductId())
                                ? drugs.get(o.getProductId()).getName() : "药品#" + o.getProductId(),
                        "repName", reps.getOrDefault(o.getRepId(), "销售员#" + o.getRepId()),
                        "amount", o.getAmount(), "status", o.getStatus()))
                .toList();

        BigDecimal achievement = ("SALES_REP".equals(role) || target.compareTo(BigDecimal.ZERO) == 0)
                ? null : ratio(sales, target);

        return linkedMap(
                "metrics", linkedMap(
                        "sales", sales,
                        "orders", completed.size(),
                        "avgOrderValue", completed.isEmpty() ? BigDecimal.ZERO
                                : sales.divide(BigDecimal.valueOf(completed.size()), 2, RoundingMode.HALF_UP),
                        "grossMargin", ratio(profit, sales),
                        "refundRate", valid.isEmpty() ? BigDecimal.ZERO
                                : BigDecimal.valueOf(refunded * 100.0 / valid.size())
                                .setScale(2, RoundingMode.HALF_UP),
                        "target", target,
                        "achievement", achievement),
                "regionDistribution", regionDistribution,
                "topProducts", topProducts,
                "topReps", topReps,
                "trend", trend,
                "recentOrders", recent,
                "scope", role);
    }

    // ==================== helpers ====================

    private Map<String, Object> drugView(Product d) {
        return linkedMap("id", d.getId(), "skuCode", d.getSkuCode(), "name", d.getName(),
                "genericName", d.getGenericName(), "category", d.getCategory(),
                "dosageForm", d.getDosageForm(), "specification", d.getSpecification(),
                "unit", d.getUnit(), "manufacturer", d.getManufacturer(),
                "shelfLifeMonths", d.getShelfLifeMonths(), "storageCondition", d.getStorageCondition(),
                "therapeuticArea", d.getTherapeuticArea(), "unitPrice", d.getUnitPrice(),
                "cost", d.getCost(), "gmpCertified", d.getGmpCertified(), "status", d.getStatus());
    }

    private Map<String, Object> invoiceView(FinInvoice i) {
        Map<Long, MdCustomer> customers = customerMap();
        Map<Long, Product> drugs = productMap();
        return linkedMap("id", i.getId(), "invoiceNo", i.getInvoiceNo(),
                "customer", customers.containsKey(i.getCustomerId())
                        ? customers.get(i.getCustomerId()).getName() : "客户#" + i.getCustomerId(),
                "drugName", drugs.containsKey(i.getDrugId())
                        ? drugs.get(i.getDrugId()).getName() : "药品#" + i.getDrugId(),
                "amount", i.getAmount(), "paidAmount", i.getPaidAmount(),
                "issueDate", i.getIssueDate(), "dueDate", i.getDueDate(), "status", i.getStatus());
    }

    private Map<String, Object> expenseView(FinExpense e) {
        return linkedMap("id", e.getId(), "expenseNo", e.getExpenseNo(),
                "departmentCode", e.getDepartmentCode(), "category", e.getCategory(),
                "amount", e.getAmount(), "expenseDate", e.getExpenseDate(),
                "status", e.getStatus(), "submittedBy", e.getSubmittedBy());
    }

    private Map<String, Object> poView(ScPurchaseOrder p, Map<Long, Product> drugs, Map<Long, MdSupplier> suppliers) {
        return linkedMap("id", p.getId(), "poNo", p.getPoNo(),
                "supplier", suppliers.containsKey(p.getSupplierId())
                        ? suppliers.get(p.getSupplierId()).getName() : "供应商#" + p.getSupplierId(),
                "drugName", drugs.containsKey(p.getDrugId())
                        ? drugs.get(p.getDrugId()).getName() : "药品#" + p.getDrugId(),
                "quantity", p.getQuantity(), "unitCost", p.getUnitCost(),
                "orderDate", p.getOrderDate(), "expectedDate", p.getExpectedDate(),
                "receivedQty", p.getReceivedQty(), "status", p.getStatus());
    }

    private Map<String, Object> approvalView(BizApproval a) {
        return linkedMap("id", a.getId(), "approvalNo", a.getApprovalNo(),
                "type", a.getType(), "title", a.getTitle(), "applicant", a.getApplicant(),
                "departmentCode", a.getDepartmentCode(), "amount", a.getAmount(),
                "status", a.getStatus(), "priority", a.getPriority(),
                "submittedAt", a.getSubmittedAt());
    }

    private Map<String, Object> risk(String level, String title, String detail) {
        return linkedMap("level", level, "title", title, "detail", detail);
    }

    private List<Map<String, Object>> financeTrend(List<FinInvoice> invoices, List<FinExpense> expenses) {
        List<Map<String, Object>> result = new ArrayList<>();
        java.util.Set<YearMonth> months = new java.util.TreeSet<>();
        invoices.forEach(i -> months.add(YearMonth.from(i.getIssueDate())));
        expenses.forEach(e -> months.add(YearMonth.from(e.getExpenseDate())));
        for (YearMonth ym : months) {
            BigDecimal revenue = invoices.stream()
                    .filter(i -> YearMonth.from(i.getIssueDate()).equals(ym))
                    .map(FinInvoice::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal collected = invoices.stream()
                    .filter(i -> YearMonth.from(i.getIssueDate()).equals(ym))
                    .map(i -> nonNull(i.getPaidAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal expense = expenses.stream()
                    .filter(e -> YearMonth.from(e.getExpenseDate()).equals(ym))
                    .map(FinExpense::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            result.add(linkedMap("month", ym.toString(), "revenue", revenue,
                    "collected", collected, "expense", expense));
        }
        return result;
    }

    private List<Map<String, Object>> aging(List<FinInvoice> invoices) {
        Map<String, BigDecimal> amount = new LinkedHashMap<>();
        Map<String, Integer> count = new LinkedHashMap<>();
        for (String bucket : List.of("未到期", "1-30天", "31-60天", "61-90天", "90天以上")) {
            amount.put(bucket, BigDecimal.ZERO);
            count.put(bucket, 0);
        }
        for (FinInvoice i : invoices) {
            BigDecimal unpaid = nonNull(i.getAmount()).subtract(nonNull(i.getPaidAmount()));
            if (unpaid.compareTo(BigDecimal.ZERO) <= 0) continue;
            long overdue = ChronoUnit.DAYS.between(i.getDueDate(), TODAY);
            String bucket;
            if (overdue <= 0) bucket = "未到期";
            else if (overdue <= 30) bucket = "1-30天";
            else if (overdue <= 60) bucket = "31-60天";
            else if (overdue <= 90) bucket = "61-90天";
            else bucket = "90天以上";
            amount.merge(bucket, unpaid, BigDecimal::add);
            count.merge(bucket, 1, Integer::sum);
        }
        return amount.entrySet().stream()
                .map(e -> linkedMap("bucket", e.getKey(), "amount", e.getValue(), "count", count.get(e.getKey())))
                .toList();
    }

    private List<Map<String, Object>> expenseByCategory(List<FinExpense> expenses) {
        Map<String, BigDecimal> map = expenses.stream()
                .collect(Collectors.groupingBy(FinExpense::getCategory,
                        Collectors.reducing(BigDecimal.ZERO, FinExpense::getAmount, BigDecimal::add)));
        return map.entrySet().stream()
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed())
                .map(e -> linkedMap("category", e.getKey(), "amount", e.getValue()))
                .toList();
    }

    private List<Map<String, Object>> expiryBuckets(List<ScInventory> inventory) {
        Map<String, BigDecimal> amount = new LinkedHashMap<>();
        Map<String, Integer> count = new LinkedHashMap<>();
        for (String bucket : List.of("90天内", "91-180天", "181-365天", "1年以上")) {
            amount.put(bucket, BigDecimal.ZERO);
            count.put(bucket, 0);
        }
        for (ScInventory i : inventory) {
            long days = ChronoUnit.DAYS.between(TODAY, i.getExpiryDate());
            String bucket;
            if (days <= 90) bucket = "90天内";
            else if (days <= 180) bucket = "91-180天";
            else if (days <= 365) bucket = "181-365天";
            else bucket = "1年以上";
            BigDecimal value = nonNull(i.getUnitCost()).multiply(BigDecimal.valueOf(i.getQuantity()));
            amount.merge(bucket, value, BigDecimal::add);
            count.merge(bucket, 1, Integer::sum);
        }
        return amount.entrySet().stream()
                .map(e -> linkedMap("bucket", e.getKey(), "value", e.getValue(), "count", count.get(e.getKey())))
                .toList();
    }

    private Map<Long, Product> productMap() {
        return productRepository.findAll().stream().collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    private Map<Long, MdCustomer> customerMap() {
        return customerRepository.findAll().stream().collect(Collectors.toMap(MdCustomer::getId, Function.identity()));
    }

    private Map<Long, MdSupplier> supplierMap() {
        return supplierRepository.findAll().stream().collect(Collectors.toMap(MdSupplier::getId, Function.identity()));
    }

    private Map<Long, MdWarehouse> warehouseMap() {
        return warehouseRepository.findAll().stream().collect(Collectors.toMap(MdWarehouse::getId, Function.identity()));
    }

    private static BigDecimal nonNull(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal ratio(BigDecimal a, BigDecimal b) {
        if (a == null || b == null || b.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ZERO;
        return a.multiply(BigDecimal.valueOf(100)).divide(b, 2, RoundingMode.HALF_UP);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static Map<String, Object> linkedMap(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
