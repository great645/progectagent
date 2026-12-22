from pathlib import Path

p = Path(r"D:\AAAA-ProjectAgent\unified-front\src\pages\SalesPerformancePage.tsx")
t = p.read_text(encoding="utf-8")
add = """
      <Card className="!mt-4 !rounded-2xl !border-slate-200" title="跨期奖金追回台账" styles={{ body: { padding: 14 } }}>
        <Table
          size="small"
          rowKey="id"
          dataSource={data?.clawbacks || []}
          pagination={false}
          locale={{ emptyText: '暂无跨期追回' }}
          columns={[
            { title: '销售代表ID', dataIndex: 'rep_id', width: 100 },
            { title: '原始月份', dataIndex: 'origin_period', width: 120 },
            { title: '追回金额', dataIndex: 'clawback_amount', width: 110, align: 'right', render: money },
            { title: '原因', dataIndex: 'reason' },
            { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color="orange">{v}</Tag> },
          ]}
        />
      </Card>
    </div>
  );
}
"""
idx = t.rfind("</Card>\n    </div>")
marker_len = len("</Card>\n    </div>\n  );\n}")
if idx == -1:
    idx = t.rfind("</Card>\r\n    </div>")
    marker_len = len("</Card>\r\n    </div>\r\n  );\r\n}")
if idx == -1:
    raise SystemExit("tail not found")
t = t[:idx] + add
p.write_text(t, encoding="utf-8")
print("patched")
