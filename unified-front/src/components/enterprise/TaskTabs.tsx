import { Tabs, type TabsProps } from 'antd';
import { useSearchParams } from 'react-router-dom';

/** 将业务子页保留在地址栏中，刷新和浏览器返回时恢复选项卡。 */
export default function TaskTabs({ items, ...props }: TabsProps) {
  const [params, setParams] = useSearchParams();
  const active = params.get('tab');
  const activeKey = items?.find(item => item.key === active)?.key ?? items?.[0]?.key;
  return <Tabs {...props} activeKey={activeKey} items={items} onChange={key => {
    const next = new URLSearchParams(params);
    next.set('tab', key);
    setParams(next);
  }} />;
}
