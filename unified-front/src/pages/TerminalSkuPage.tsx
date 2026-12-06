export default function TerminalSkuPage() {
  return (
    <iframe
      title="SKU Top200 排名"
      src="/reports/terminal-ranking.html?panel=panel-sku&only=1"
      className="w-full border-0 rounded-2xl bg-white"
      style={{ height: 'calc(100vh - 112px)' }}
    />
  );
}
