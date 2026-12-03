import { Suspense, useEffect, useState } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { Card, Tabs, Select, Grid, Skeleton, Result, Button, Empty, Typography, Space, theme } from 'antd';
import {
  UserOutlined,
  CalendarOutlined,
  FileTextOutlined,
  DollarOutlined,
  ClockCircleOutlined,
  WalletOutlined,
  AppstoreOutlined,
  GiftOutlined,
  HomeOutlined,
  CheckSquareOutlined,
  SolutionOutlined,
  LogoutOutlined,
  StarOutlined,
} from '@ant-design/icons';
import { portalService } from './portalService.js';
import { MyHome } from './panels/MyHome.jsx';
import { MyProfile } from './panels/MyProfile.jsx';
import { MyLeave } from './panels/MyLeave.jsx';
import { MyWfh } from './panels/MyWfh.jsx';
import { MyPayslips } from './panels/MyPayslips.jsx';
import { MyOnboarding } from './panels/MyOnboarding.jsx';
import { portalPanels as hrmsPortalPanels } from '../../hrms/index.js';
import { portalPanels as payrollPortalPanels } from '../../payroll/index.js';
import { leaveActions, profileActions, MyDocumentsPanel } from '../../core/portal/index.js';

const { Title, Text } = Typography;

const PANEL_ICONS = {
  profile: <UserOutlined />,
  leave: <CalendarOutlined />,
  wfh: <HomeOutlined />,
  documents: <FileTextOutlined />,
  payslips: <DollarOutlined />,
  timesheet: <ClockCircleOutlined />,
  taxDeclaration: <FileTextOutlined />,
  claims: <WalletOutlined />,
  fbp: <GiftOutlined />,
  onboarding: <CheckSquareOutlined />,
  settlement: <SolutionOutlined />,
  exit: <LogoutOutlined />,
  reviews: <StarOutlined />,
};

const PANEL_COMPONENTS = {
  profile: MyProfile,
  leave: MyLeave,
  wfh: MyWfh,
  documents: MyDocumentsPanel,
  payslips: MyPayslips,
  onboarding: MyOnboarding,
};

/** The Home tab's key (W-123 §3). Mounted here, not by the server: a server panel with this code is ignored. */
const HOME_KEY = 'home';

/** Keys the portal answers that are not server panels: Home, and the old links it redirects (D-57). */
const LOCAL_KEYS = new Set([HOME_KEY, 'holidays', 'tax', 'form-16']);

const modulePanels = [...(hrmsPortalPanels || []), ...(payrollPortalPanels || [])];
const MODULE_PANEL_COMPONENTS = Object.fromEntries(
  modulePanels.map((p) => [p.code, p.component])
);

export function PortalLayout() {
  const { panelId } = useParams();
  const navigate = useNavigate();
  const [panels, setPanels] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const { token } = theme.useToken();
  // A phone is below the md breakpoint, read the way the shell reads it (AppShell.jsx, W-80.1). Until the
  // breakpoints answer, `md` is undefined and the screen counts as a desktop.
  const screens = Grid.useBreakpoint();
  const phone = screens.md === false;

  const fetchPanels = async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await portalService.getPanels();
      setPanels(Array.isArray(data) ? data.filter((p) => p?.code !== HOME_KEY) : []);
    } catch (err) {
      setError(err?.response?.data?.message || err.message || 'Failed to load portal panels');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    fetchPanels();
  }, []);

  useEffect(() => {
    if (panelId === 'holidays') {
      navigate('/holidays', { replace: true });
    } else if (panelId === 'tax' || panelId === 'form-16') {
      navigate('/me/taxDeclaration?tab=form-16', { replace: true });
    }
  }, [panelId, navigate]);

  if (loading) {
    return (
      <div style={{ padding: token.paddingLG }} data-testid="portal-loading">
        <Card variant="borderless">
          <Skeleton active paragraph={{ rows: 8 }} />
        </Card>
      </div>
    );
  }

  if (error) {
    return (
      <div style={{ padding: token.paddingLG }} data-testid="portal-error">
        <Card variant="borderless">
          <Result
            status="error"
            title="Unable to Access Self-Service Portal"
            subTitle={error}
            extra={
              <Button type="primary" onClick={fetchPanels}>
                Retry
              </Button>
            }
          />
        </Card>
      </div>
    );
  }

  if (!panels || panels.length === 0) {
    return (
      <div style={{ padding: token.paddingLG }} data-testid="portal-empty">
        <Card variant="borderless" style={{ borderRadius: token.borderRadiusLG, textAlign: 'center', padding: token.paddingLG }}>
          <Empty
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={
              <div>
                <Title level={4}>Self-Service Portal Unavailable</Title>
                <Text type="secondary">
                  No self-service panels are available for your account. Please contact your administrator.
                </Text>
              </div>
            }
          />
        </Card>
      </div>
    );
  }

  // W-123 §3: `/me` opens on Home.
  const activeKey = panelId && (panelId === HOME_KEY || panels.some((p) => p.code === panelId))
    ? panelId
    : HOME_KEY;

  if (panelId && !LOCAL_KEYS.has(panelId) && !panels.some((p) => p.code === panelId)) {
    return (
      <div style={{ padding: token.paddingLG }} data-testid="portal-panel-forbidden">
        <Card variant="borderless">
          <Result
            status="403"
            title="Panel Not Available"
            subTitle="You do not have access to this self-service panel, or your organization does not hold the required module."
            extra={
              <Button type="primary" onClick={() => navigate('/me')}>
                Return to Portal
              </Button>
            }
          />
        </Card>
      </div>
    );
  }

  const tabItems = panels.map((panel) => {
    const Component = PANEL_COMPONENTS[panel.code] || MODULE_PANEL_COMPONENTS[panel.code];
    return {
      key: panel.code,
      label: (
        <Space size="small">
          {PANEL_ICONS[panel.code] || <AppstoreOutlined />}
          <span>{panel.title}</span>
        </Space>
      ),
      children: Component ? (
        // The tab bar already leaves marginMD below it; a second margin here doubled the gap (D-56).
        <div>
          <Suspense fallback={<Skeleton active paragraph={{ rows: 6 }} />}>
            <Component
              panel={panel}
              actions={panel.code === 'leave' ? leaveActions : panel.code === 'profile' ? profileActions : null}
              onNavigate={navigate}
            />
          </Suspense>
        </div>
      ) : (
        <Empty description="Panel component not found" />
      ),
    };
  });

  const holidayTab = {
    key: 'holidays',
    label: (
      <Space size="small">
        <CalendarOutlined />
        <span>Holiday Calendar</span>
      </Space>
    ),
    children: null,
  };

  const homeTab = {
    key: HOME_KEY,
    label: (
      <Space size="small">
        <HomeOutlined />
        <span>Home</span>
      </Space>
    ),
    children: (
      <div>
        <Suspense fallback={<Skeleton active paragraph={{ rows: 6 }} />}>
          <MyHome panels={panels} />
        </Suspense>
      </div>
    ),
  };

  const allTabs = panels.length > 0 ? [homeTab, ...tabItems, holidayTab] : tabItems;

  const openTab = (key) => {
    if (key === 'holidays') {
      navigate('/holidays');
    } else {
      navigate(`/me/${key}`);
    }
  };

  return (
    <div className="saas-page-container" style={{ width: '100%' }} data-testid="portal-layout">
      <div style={{ marginBottom: token.marginMD }}>
        <Title level={2} style={{ margin: 0 }}>
          Employee Self-Service
        </Title>
        <Text type="secondary">Manage your personal records, leave, documents, and statements.</Text>
      </div>

      <Card
        variant="borderless"
        className="saas-card"
        style={{
          borderRadius: token.borderRadiusLG,
        }}
        styles={{ body: { padding: `${token.paddingSM}px ${token.paddingLG}px ${token.paddingLG}px` } }}
      >
        {phone ? (
          // W-123 §3: on a phone one section picker stands in for the tab strip. The shell's drawer stays the
          // only menu on the screen.
          <>
            <Select
              id="portal-section-picker"
              data-testid="portal-section-picker"
              aria-label="Portal section"
              value={activeKey}
              onChange={openTab}
              options={allTabs.map((tab) => ({ value: tab.key, label: tab.label }))}
              size="large"
              style={{ width: '100%', marginBottom: token.marginMD }}
            />
            {allTabs.find((tab) => tab.key === activeKey)?.children}
          </>
        ) : (
          <Tabs
            activeKey={activeKey}
            onChange={openTab}
            items={allTabs}
            type="line"
            size="large"
            tabBarStyle={{ marginBottom: token.marginMD }}
          />
        )}
      </Card>
    </div>
  );
}

export default PortalLayout;
