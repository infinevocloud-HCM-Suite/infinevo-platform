import PropTypes from 'prop-types';
import { useLocation, useNavigate, Outlet } from 'react-router-dom';
import { Layout, Menu, Alert, Button, theme } from 'antd';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import {
  CalendarOutlined,
  SafetyCertificateOutlined,
  MedicineBoxOutlined,
  BankOutlined,
  GiftOutlined,
  FileDoneOutlined,
  FileTextOutlined,
  AuditOutlined,
  CompassOutlined,
  WalletOutlined,
  SolutionOutlined,
} from '@ant-design/icons';

const { Sider, Content } = Layout;

export const SETTINGS_MENU_ITEMS = [
  {
    key: '/payroll/settings/pay-schedule',
    icon: <CalendarOutlined />,
    label: 'Pay Schedule',
  },
  {
    key: '/payroll/settings/epf',
    icon: <SafetyCertificateOutlined />,
    label: 'EPF',
  },
  {
    key: '/payroll/settings/esi',
    icon: <MedicineBoxOutlined />,
    label: 'ESI',
  },
  {
    key: '/payroll/settings/professional-tax',
    icon: <BankOutlined />,
    label: 'Professional Tax',
  },
  {
    key: '/payroll/settings/tds',
    icon: <AuditOutlined />,
    label: 'TDS',
  },
  {
    key: '/payroll/settings/fbp',
    icon: <GiftOutlined />,
    label: 'Flexible Benefit Plan',
  },
  {
    key: '/payroll/settings/tax-declaration',
    icon: <FileDoneOutlined />,
    label: 'Tax declaration',
  },
  {
    key: '/payroll/settings/form-16',
    icon: <FileTextOutlined />,
    label: 'Form 16',
  },
  {
    key: '/payroll/settings/final-settlement',
    icon: <SolutionOutlined />,
    label: 'Final settlement',
  },
  {
    key: '/payroll/settings/bank-files',
    icon: <WalletOutlined />,
    label: 'Bank files',
  },
  {
    key: '/payroll/settings/guided-setup',
    icon: <CompassOutlined />,
    label: 'Guided Setup Wizard',
  },
  {
    key: '/payroll/settings/tds-deductor',
    icon: <AuditOutlined />,
    label: 'TDS deductor',
  },
];

export function SettingsLayout({ children }) {
  const location = useLocation();
  const navigate = useNavigate();
  const { token } = theme.useToken();

  const selectedKey =
    SETTINGS_MENU_ITEMS.find((item) => location.pathname.startsWith(item.key))?.key ||
    SETTINGS_MENU_ITEMS[0].key;

  return (
    <div className="saas-page-container fadeSlideUp" style={{ width: '100%' }}>
      <PageHeader
        title="Payroll Settings"
        subtitle="Configure organization-wide payroll schedules, statutory settings, and benefits."
        breadcrumbs={[
          { label: 'Payroll', to: '/payroll' },
          { label: 'Settings' },
        ]}
      />

      <Layout
        className="saas-card"
        style={{
          background: token.colorBgContainer,
          borderRadius: 14,
          border: `1px solid ${token.colorBorderSecondary}`,
          overflow: 'hidden',
          boxShadow: '0 4px 20px -2px rgba(15, 23, 42, 0.05)',
        }}
      >
        <Sider
          width={240}
          style={{
            background: token.colorBgContainer,
            borderRight: `1px solid ${token.colorBorderSecondary}`,
          }}
        >
          <Menu
            mode="inline"
            selectedKeys={[selectedKey]}
            items={SETTINGS_MENU_ITEMS}
            onClick={({ key }) => navigate(key)}
            style={{ height: '100%', borderRight: 0, paddingTop: token.paddingXS }}
          />
        </Sider>

        <Content style={{ padding: token.paddingLG, minHeight: 520, background: token.colorBgContainer }}>
          {['/payroll/settings/epf', '/payroll/settings/esi', '/payroll/settings/professional-tax'].some((p) =>
            location.pathname.startsWith(p)
          ) &&
            !location.pathname.includes('/payroll/settings/guided-setup') && (
              <Alert
                message="First time setting up statutory compliance?"
                description={
                  <span>
                    Establish your EPF, ESI, and state Professional Tax rules in minutes with our step-by-step wizard.{' '}
                    <Button
                      type="link"
                      style={{ padding: 0 }}
                      onClick={() => navigate('/payroll/settings/guided-setup')}
                      data-testid="link-launch-guided-setup"
                    >
                      Launch Guided Setup Wizard →
                    </Button>
                  </span>
                }
                type="info"
                showIcon
                closable
                style={{ marginBottom: token.marginMD }}
                data-testid="banner-guided-setup"
              />
            )}
          {children || <Outlet />}
        </Content>
      </Layout>
    </div>
  );
}

SettingsLayout.propTypes = {
  children: PropTypes.node,
};
