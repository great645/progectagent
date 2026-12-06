export default function TerminalRankingPage() {
  return (
    <iframe
      title="终端客户排名"
      src="/reports/terminal-ranking.html?panel=panel-rank&only=1"
      className="w-full border-0 rounded-2xl bg-white"
      style={{ height: 'calc(100vh - 112px)' }}
    />
  );
}
