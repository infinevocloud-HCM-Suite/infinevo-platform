import { useState, useEffect, useCallback } from 'react';
import PropTypes from 'prop-types';
import { useDispatch, useSelector } from 'react-redux';
import { useParams } from 'react-router-dom';
import {
  Card,
  Descriptions,
  Table,
  Button,
  DatePicker,
  Space,
  Typography,
  Tag,
  Modal,
  Spin,
  Empty,
  Divider,
} from 'antd';
import { PlusOutlined, EditOutlined, CloseCircleOutlined, FileTextOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { useCan, NotEntitled } from '@shell/screens';
import { salaryService } from './salaryService.js';
import { StatutoryProfileCard } from './StatutoryProfileCard.jsx';
import { EmployeeTdsCard } from './EmployeeTdsCard.jsx';
import { ScheduledEarningsPanel } from './ScheduledEarningsPanel.jsx';
import { BonusPayoutsPanel } from './BonusPayoutsPanel.jsx';
import { IssueLetterDrawer } from './IssueLetterDrawer.jsx';
import { SalarySetupDrawer } from './SalarySetupDrawer.jsx';
import { StatutoryProfileDrawer } from './StatutoryProfileDrawer.jsx';
import { fetchActiveComponents } from './salarySlice.js';
import { componentTypeTag } from './componentType.js';
import { payoutSummary } from './payoutFrequency.js';
import { StatutoryContributionsTable } from './StatutoryContributionsTable.jsx';
import { statutoryService } from '../settings/statutoryService.js';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { EMPTY, formatDate, formatMoney, humanize } from '@shared/ui/format.js';
import { MoneyText } from '@shared/ui/MoneyText.jsx';

const { Title, Text } = Typography;

const NO_COMPONENTS = { earnings: [], benefits: [], reimbursements: [] };

export function SalaryTab({ employeeId: propEmployeeId, employee }) {
  const params = useParams();
  const employeeId = propEmployeeId || employee?.id || params?.id;

  const canRead = useCan('payroll.salary.read');
  const canManage = useCan('payroll.salary.manage');
  // W-124.4: the salary revision letter, for whoever issues letters.
  const canIssueLetter = useCan('core.letter.issue');
  const [letterVersion, setLetterVersion] = useState(null);
  const dispatch = useDispatch();
  const catalogue = useSelector((state) => state.salary?.components) || NO_COMPONENTS;

  const [asOfDate, setAsOfDate] = useState(dayjs().format('YYYY-MM-DD'));
  const [currentVersion, setCurrentVersion] = useState(null);
  const [versions, setVersions] = useState([]);
  const [loading, setLoading] = useState(false);

  const [formOpen, setFormOpen] = useState(false);
  const [formMode, setFormMode] = useState('create');
  const [selectedVersion, setSelectedVersion] = useState(null);
  // Bumped when the drawer saves the statutory profile, so the card below re-reads it.
  const [profileKey, setProfileKey] = useState(0);
  // The statutory profile drawer (D-143), opened from the card with the profile the card shows.
  const [statutoryOpen, setStatutoryOpen] = useState(false);
  const [statutoryProfile, setStatutoryProfile] = useState(null);
  // The company's EPF and ESI switches decide which employer lines the structure shows (W-76.2).
  const [companyEpf, setCompanyEpf] = useState(null);
  const [companyEsi, setCompanyEsi] = useState(null);

  // The earning catalogue, for the Component type column (W-117), as SalarySetupDrawer loads it.
  useEffect(() => {
    if (canRead) dispatch(fetchActiveComponents());
  }, [canRead, dispatch]);

  useEffect(() => {
    if (!canRead) return undefined;
    let live = true;
    Promise.allSettled([statutoryService.get('epf'), statutoryService.get('esi')]).then(([epf, esi]) => {
      if (!live) return;
      setCompanyEpf(epf.status === 'fulfilled' ? epf.value : null);
      setCompanyEsi(esi.status === 'fulfilled' ? esi.value : null);
    });
    return () => {
      live = false;
    };
  }, [canRead]);

  const loadData = useCallback(async () => {
    if (!employeeId || !canRead) return;
    setLoading(true);
    try {
      const [versionsData, asOfData] = await Promise.allSettled([
        salaryService.versions(employeeId),
        salaryService.asOf(employeeId, asOfDate),
      ]);

      if (versionsData.status === 'fulfilled') {
        setVersions(versionsData.value || []);
      } else {
        setVersions([]);
      }

      if (asOfData.status === 'fulfilled') {
        setCurrentVersion(asOfData.value || null);
      } else {
        setCurrentVersion(null);
      }
    } catch (err) {
      errorMsg(err);
    } finally {
      setLoading(false);
    }
  }, [employeeId, asOfDate, canRead]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  if (!canRead) {
    return <NotEntitled action="payroll.salary.read" />;
  }

  const handleCancelVersion = (record) => {
    Modal.confirm({
      title: 'Cancel Salary Version',
      content: `Are you sure you want to cancel the salary version effective from ${formatDate(record.effectiveFrom)}?`,
      okText: 'Cancel Version',
      okType: 'danger',
      onOk: async () => {
        try {
          await salaryService.cancel(employeeId, record.id);
          await successMsg('Version Cancelled', 'Salary version has been cancelled.');
          loadData();
        } catch (err) {
          errorMsg(err);
        }
      },
    });
  };

  // W-117: the structure item carries no type flags, so the component is looked up in the catalogue
  // of its kind. A component deleted since the version was written is not there and shows '—'.
  const componentColumns = (kind) => [
    {
      title: 'Component type',
      dataIndex: 'componentId',
      key: 'componentType',
      width: 160,
      render: (id) => {
        const component = (catalogue[kind] || []).find((c) => c.id === id);
        return component ? componentTypeTag(component, kind) : EMPTY;
      },
    },
    {
      title: 'Name',
      dataIndex: 'componentName',
      key: 'componentName',
      render: (n, r) => (
        <>
          <Text strong>{n}</Text>
          {kind === 'earnings' && r.payouts?.length > 0 && !r.includedInCtc && (
            <Tag style={{ marginLeft: 8 }} data-testid={`outside-ctc-${r.componentCode}`}>
              Outside CTC
            </Tag>
          )}
        </>
      ),
    },
    {
      title: 'Calculation',
      dataIndex: 'calculationType',
      key: 'calculationType',
      width: 120,
      render: (t) => <Tag>{humanize(t)}</Tag>,
    },
    {
      title: 'Value / %',
      dataIndex: 'value',
      key: 'value',
      width: 120,
      render: (val, r) => {
        if (r.calculationType === 'PERCENTAGE') return `${val}% of ${r.percentageOf || 'Basic'}`;
        if (r.payouts?.length > 0) return `${formatMoney(r.annualAmount)} a year`;
        return formatMoney(val);
      },
    },
    {
      title: 'Monthly Amount',
      dataIndex: 'monthlyAmount',
      key: 'monthlyAmount',
      width: 140,
      align: 'right',
      render: (amt, r) => {
        // W-124.1: a variable line pays only in its payout months.
        if (r.payouts?.length > 0) {
          return <Text type="secondary">{payoutSummary(r.payouts, formatMoney)}</Text>;
        }
        return amt != null ? <MoneyText value={amt} /> : EMPTY;
      },
    },
    {
      title: 'Annual Amount',
      dataIndex: 'annualAmount',
      key: 'annualAmount',
      width: 140,
      align: 'right',
      render: (amt) => (amt != null ? <MoneyText value={amt} /> : EMPTY),
    },
    {
      title: 'Status',
      dataIndex: 'enabled',
      key: 'enabled',
      width: 100,
      render: (enabled) => (
        <Tag color={enabled ? 'green' : 'default'}>{enabled ? 'Active' : 'Disabled'}</Tag>
      ),
    },
  ];

  const versionColumns = [
    {
      title: 'Effective From',
      dataIndex: 'effectiveFrom',
      key: 'effectiveFrom',
      render: (d) => <Text strong>{formatDate(d)}</Text>,
    },
    {
      title: 'Annual CTC',
      dataIndex: 'annualCtc',
      key: 'annualCtc',
      align: 'right',
      render: (val) => (val != null ? <MoneyText value={val} /> : EMPTY),
    },
    {
      title: 'Monthly CTC',
      dataIndex: 'monthlyCtc',
      key: 'monthlyCtc',
      align: 'right',
      render: (val) => (val != null ? <MoneyText value={val} /> : EMPTY),
    },
    {
      title: 'Change',
      dataIndex: 'changeInPercent',
      key: 'changeInPercent',
      render: (val) => (val != null ? `${val}%` : EMPTY),
    },
    {
      title: 'Notes',
      dataIndex: 'notes',
      key: 'notes',
      render: (notes) => notes || EMPTY,
    },
    {
      title: 'Status',
      dataIndex: 'cancelled',
      key: 'cancelled',
      render: (cancelled) => (
        <Tag color={cancelled ? 'default' : 'success'}>
          {cancelled ? 'Cancelled' : 'Active'}
        </Tag>
      ),
    },
    {
      title: 'Actions',
      key: 'actions',
      render: (_, record) => (
        <Space>
          <Button
            type="text"
            size="small"
            icon={<EditOutlined />}
            disabled={record.cancelled || !canManage}
            onClick={() => {
              setSelectedVersion(record);
              setFormMode('edit');
              setFormOpen(true);
            }}
          >
            Edit
          </Button>
          <Button
            type="text"
            danger
            size="small"
            icon={<CloseCircleOutlined />}
            disabled={record.cancelled || !canManage}
            onClick={() => handleCancelVersion(record)}
          >
            Cancel
          </Button>
          {canIssueLetter && !record.cancelled && (
            <Button
              type="text"
              size="small"
              icon={<FileTextOutlined />}
              aria-label={`Letter for the version from ${formatDate(record.effectiveFrom)}`}
              onClick={() => setLetterVersion(record)}
            >
              Letter
            </Button>
          )}
        </Space>
      ),
    },
  ];

  return (
    <div>
      <Spin spinning={loading}>
        {/* Top Control Bar */}
        <Card variant="borderless" style={{ marginBottom: 24 }}>
          <div
            style={{
              display: 'flex',
              justifyContent: 'space-between',
              alignItems: 'center',
              flexWrap: 'wrap',
              gap: 16,
            }}
          >
            <Space align="center">
              <Text strong>As of Date:</Text>
              <DatePicker
                value={dayjs(asOfDate)}
                format="YYYY-MM-DD"
                allowClear={false}
                onChange={(d) => {
                  if (d) setAsOfDate(d.format('YYYY-MM-DD'));
                }}
              />
            </Space>

            <Space>
              {!currentVersion && versions.length === 0 && canManage && (
                <Button
                  id="btn-create-salary-top"
                  type="primary"
                  icon={<PlusOutlined />}
                  onClick={() => {
                    setSelectedVersion(null);
                    setFormMode('create');
                    setFormOpen(true);
                  }}
                >
                  Set up salary
                </Button>
              )}

              {(currentVersion || versions.length > 0) && canManage && (
                <Button
                  id="btn-revise-salary-structure"
                  type="primary"
                  icon={<PlusOutlined />}
                  onClick={() => {
                    setSelectedVersion(currentVersion || versions[0]);
                    setFormMode('revise');
                    setFormOpen(true);
                  }}
                >
                  Revise
                </Button>
              )}
            </Space>
          </div>
        </Card>

        {/* Current In-Force Version */}
        {currentVersion ? (
          <Card
            variant="borderless"
            title={
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                <Title level={5} style={{ margin: 0 }}>
                  Active Structure (Effective {formatDate(currentVersion.effectiveFrom)})
                </Title>
                {currentVersion.changeInPercent != null && (
                  <Tag color="blue">Change: {String(currentVersion.changeInPercent)}%</Tag>
                )}
              </div>
            }
            style={{ marginBottom: 24 }}
          >
            <Descriptions bordered size="small" style={{ marginBottom: 24 }}>
              <Descriptions.Item label="Annual CTC">
                <Text strong>{String(currentVersion.annualCtc)}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="Monthly CTC">
                <Text strong>{String(currentVersion.monthlyCtc)}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="Effective From">
                {formatDate(currentVersion.effectiveFrom)}
              </Descriptions.Item>
              <Descriptions.Item label="Change (%)">
                {currentVersion.changeInPercent != null
                  ? `${currentVersion.changeInPercent}%`
                  : '-'}
              </Descriptions.Item>
              <Descriptions.Item label="Notes" span={2}>
                {currentVersion.notes || '-'}
              </Descriptions.Item>
            </Descriptions>

            {/* Earnings Table */}
            <Title level={5}>Earnings</Title>
            <Table
              dataSource={currentVersion.earnings || []}
              columns={componentColumns('earnings')}
              rowKey={(r) => r.componentId || r.id}
              pagination={false}
              size="small"
              style={{ marginBottom: 24 }}
            />

            {/* Benefits Table */}
            {(currentVersion.benefits?.length > 0 || true) && (
              <>
                <Title level={5}>Benefits</Title>
                <Table
                  dataSource={currentVersion.benefits || []}
                  columns={componentColumns('benefits')}
                  rowKey={(r) => r.componentId || r.id}
                  pagination={false}
                  size="small"
                  style={{ marginBottom: 24 }}
                />
              </>
            )}

            {/* Reimbursements Table */}
            {(currentVersion.reimbursements?.length > 0 || true) && (
              <>
                <Title level={5}>Reimbursements</Title>
                <Table
                  dataSource={currentVersion.reimbursements || []}
                  columns={componentColumns('reimbursements')}
                  rowKey={(r) => r.componentId || r.id}
                  pagination={false}
                  size="small"
                  style={{ marginBottom: 24 }}
                />
              </>
            )}

            {/* Statutory Contributions (W-75.2, D-130) */}
            <Title level={5}>Statutory Contributions</Title>
            <StatutoryContributionsTable
              statutory={currentVersion.statutory || []}
              epfSetting={companyEpf}
              esiSetting={companyEsi}
            />
          </Card>
        ) : (
          <Card variant="borderless" style={{ marginBottom: 24, textAlign: 'center', padding: '32px 0' }}>
            <Empty
              description="No salary structure active as of this date"
              image={Empty.PRESENTED_IMAGE_SIMPLE}
            >
              {canManage && (
                <Button
                  id="btn-create-salary-structure"
                  type="primary"
                  icon={<PlusOutlined />}
                  onClick={() => {
                    setSelectedVersion(null);
                    setFormMode('create');
                    setFormOpen(true);
                  }}
                >
                  Set up salary
                </Button>
              )}
            </Empty>
          </Card>
        )}

        {/* Statutory Profile Section */}
        {employeeId && (
          <StatutoryProfileCard
            key={profileKey}
            employeeId={employeeId}
            canManage={canManage}
            onEdit={(profile) => {
              setStatutoryProfile(profile);
              setStatutoryOpen(true);
            }}
          />
        )}

        {/* TDS figures for the financial year (D-145); the card checks payroll.tax_declaration.read */}
        {employeeId && <EmployeeTdsCard employeeId={employeeId} />}

        {/* Variable pay: planned, to pay and paid per payout month (W-124.2) */}
        {employeeId && <BonusPayoutsPanel employeeId={employeeId} />}

        {/* Scheduled earnings (W-73.6) */}
        {employeeId && <ScheduledEarningsPanel employeeId={employeeId} />}

        <Divider style={{ margin: '32px 0' }} />

        {/* All Versions History Table */}
        <Card
          variant="borderless"
          title={<Title level={5} style={{ margin: 0 }}>Salary Versions History</Title>}
          style={{ marginBottom: 24 }}
        >
          <Table
            dataSource={versions}
            columns={versionColumns}
            rowKey="id"
            pagination={{ pageSize: 10 }}
            size="small"
            rowClassName={(record) => (record.cancelled ? 'cancelled-version-row' : '')}
            onRow={(record) =>
              record.cancelled
                ? {
                    style: {
                      textDecoration: 'line-through',
                      opacity: 0.65,
                    },
                  }
                : {}
            }
          />
        </Card>
      </Spin>

      {/* Salary setup drawer (W-75.2): create, revise and edit a future version */}
      {formOpen && canManage && (
        <SalarySetupDrawer
          open={formOpen}
          onClose={() => {
            setFormOpen(false);
            setSelectedVersion(null);
          }}
          onSuccess={() => {
            loadData();
          }}
          onProfileSaved={() => setProfileKey((k) => k + 1)}
          employeeId={employeeId}
          mode={formMode}
          initialValues={selectedVersion}
          dateOfJoining={employee?.dateOfJoining || null}
        />
      )}

      {/* Statutory profile drawer (D-143): the profile alone, no salary version touched */}
      {statutoryOpen && canManage && employeeId && (
        <StatutoryProfileDrawer
          open={statutoryOpen}
          onClose={() => setStatutoryOpen(false)}
          employeeId={employeeId}
          profile={statutoryProfile}
          onSaved={() => setProfileKey((k) => k + 1)}
        />
      )}

      {/* W-124.4: the salary revision letter for one saved version */}
      {letterVersion && (
        <IssueLetterDrawer open version={letterVersion} onClose={() => setLetterVersion(null)} />
      )}
    </div>
  );
}

SalaryTab.propTypes = {
  employeeId: PropTypes.string,
  employee: PropTypes.shape({
    id: PropTypes.string,
    dateOfJoining: PropTypes.string,
  }),
};
