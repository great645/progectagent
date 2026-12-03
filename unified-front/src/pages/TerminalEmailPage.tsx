export default function TerminalEmailPage() {
  return (
    <iframe
      title="预警邮件预览"
      src="/reports/terminal-email.html"
      className="w-full border-0 rounded-2xl bg-white"
      style={{ height: 'calc(100vh - 112px)' }}
    />
  );
}
