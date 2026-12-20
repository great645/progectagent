import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { ConfigProvider, App as AntdApp } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import App from './App';
import './index.css';

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <BrowserRouter>
      <ConfigProvider
        locale={zhCN}
        theme={{
          token: {
            colorPrimary: '#1559cb',
            colorBgContainer: '#ffffff',
            colorBgElevated: '#ffffff',
            colorBorder: '#e5e7eb',
            colorBorderSecondary: '#e1e9f5',
            borderRadius: 6,
            colorLink: '#164fae',
            controlHeight: 34,
            colorText: '#13294b',
            colorTextSecondary: '#435a79',
            fontFamily: "'Microsoft YaHei UI', 'PingFang SC', -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif",
          },
          components: {
            Button: { primaryShadow: 'none', defaultShadow: 'none' },
            Menu: {
              itemBg: 'transparent',
              subMenuItemBg: 'transparent',
              itemSelectedBg: 'rgba(21, 89, 203, 0.08)',
              itemHoverBg: 'rgba(21, 89, 203, 0.04)',
              itemSelectedColor: '#1559cb',
            },
            Card: {
              colorBgContainer: '#ffffff',
            },
            Table: {
              colorBgContainer: '#ffffff',
              headerBg: '#f0f5fc',
            },
            Modal: {
              contentBg: '#ffffff',
              headerBg: '#ffffff',
            },
          },
        }}
      >
        <AntdApp>
          <App />
        </AntdApp>
      </ConfigProvider>
    </BrowserRouter>
  </React.StrictMode>,
);
