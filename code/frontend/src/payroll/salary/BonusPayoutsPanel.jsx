import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Button, Card, Input, Modal, Select, Space, Table, Tag, Typography } from 'antd';
import { EditOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { salaryService } from './salaryService.js';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { EMPTY, formatMonth, formatMoney } from '@shared/ui/format.js';
import { MoneyText } from '@shared/ui/MoneyText.jsx';

const { Title, Text } = Typography;

const STATUS = {
  PAID: { label: 'Paid', color: 'green' },
  IN_RUN: { label: 'In pay run', color: 'blue' },
  NOT_PAID: { label: 'Not paid', color: 'red' },
  UPCOMING: { label: 'To be paid', color: 'gold' },
};

/** The financial year (April-March) a date falls in, by its starting year. */
export function financialYearOf(date = new Date()) {
  return date.getMonth() >= 3 ? date.getFullYear() : date.getFullYear() - 1;
}

function fyLabel(start) {
  return `${start}-${String((start + 1) % 100).padStart(2, '0')}`;
}

/** One table row per payout month, the component's name on its first month only. */
export function payoutRows(view) {
  const rows = [];
  for (const line of view?.lines || []) {
    line.months.forEach((m, i) => {
      rows.push({ key: `${line.componentId}-${m.period}`, line, first: i === 0, span: i === 0 ? line.months.length : 0, ...m });
    });
  }
  return rows;
}

/**
 * W-124.2: an employee's variable pay for a financial year, HR view only: each payout month's planned
 * amount, what will be paid, and what pay runs have paid. HR can change what an unpaid month pays without
 * a new version; CTC keeps the planned amount.
 */
export function BonusPayoutsPanel({ employeeId }) {
  const canRead = useCan('payroll.salary.read');
  const canManage = useCan('payroll.salary.manage');
  const [year, setYear] = useState(financialYearOf());
  const [view, setView] = useState(null);
  const [loading, setLoading] = useState(false);
  const [editing, setEditing] = useState(null);
  const [amount, setAmount] = useState('');
  const [saving, setSaving] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setView(await salaryService.bonusPayouts(employeeId, year));
    } catch (err) {
      setView(null);
      errorMsg(err);
    } finally {
      setLoading(false);
    }
  }, [employeeId, year]);

  useEffect(() => {
    if (canRead && employeeId) load();
  }, [canRead, employeeId, load]);

  if (!canRead) return null;
  if (!loading && (!view || view.lines.length === 0)) return null;

  const openEdit = (row) => {
    setEditing(row);
    setAmount(String(row.toPay ?? ''));
  };

  const save = async (value) => {
    setSaving(true);
    try {
      setView(await salaryService.setBonusPayAmount(employeeId, editing.line.componentId, editing.period, value));
      successMsg('Saved', `${editing.line.componentName} for ${formatMonth(editing.period)} updated.`);
      setEditing(null);
    } catch (err) {
      errorMsg(err);
    } finally {
      setSaving(false);
    }
  };

  const amountValid = amount !== '' && Number.isFinite(Number(amount)) && Number(amount) >= 0;

  const columns = [
    {
      title: 'Component',
      key: 'component',
      onCell: (r) => ({ rowSpan: r.span }),
      render: (_, r) => (
        <Space direction="vertical" size={0}>
          <Text strong>{r.line.componentName}</Text>
          <Text type="secondary" style={{ fontSize: 12 }}>
            {formatMoney(r.line.plannedAnnual)} a year{r.line.includedInCtc ? '' : ' · Outside CTC'}
          </Text>
          {r.line.upToAmount != null && (
            <Text type="secondary" style={{ fontSize: 12 }}>
              Up to {formatMoney(r.line.upToAmount)}, based on performance
            </Text>
          )}
        </Space>
      ),
    },
    { title: 'Month', dataIndex: 'period', key: 'period', render: (p) => formatMonth(p) },
    { title: 'Planned', dataIndex: 'planned', key: 'planned', align: 'right', render: (v) => <MoneyText value={v} /> },
    {
      title: 'To pay',
      dataIndex: 'toPay',
      key: 'toPay',
      align: 'right',
      render: (v, r) => (
        <Space size={4}>
          <MoneyText value={v} />
          {r.changed && <Tag color="purple">Changed</Tag>}
        </Space>
      ),
    },
    {
      title: 'Paid',
      dataIndex: 'paid',
      key: 'paid',
      align: 'right',
      render: (v, r) => (r.status === 'PAID' || r.status === 'IN_RUN' ? <MoneyText value={v} /> : EMPTY),
    },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: (s) => <Tag color={STATUS[s]?.color}>{STATUS[s]?.label || s}</Tag>,
    },
    {
      title: '',
      key: 'action',
      render: (_, r) =>
        canManage && r.editable ? (
          <Button
            size="small"
            type="link"
            icon={<EditOutlined />}
            aria-label={`Change ${r.line.componentName} for ${formatMonth(r.period)}`}
            onClick={() => openEdit(r)}
          >
            Change
          </Button>
        ) : null,
    },
  ];

  return (
    <Card
      data-testid="bonus-payouts"
      style={{ marginTop: 16 }}
      title={<Title level={5} style={{ margin: 0 }}>Variable pay</Title>}
      extra={
        <Select
          aria-label="Financial year"
          size="small"
          value={year}
          onChange={setYear}
          options={[year - 1, year, year + 1]
            .filter((y, i, a) => a.indexOf(y) === i)
            .map((y) => ({ value: y, label: `FY ${fyLabel(y)}` }))}
          style={{ width: 120 }}
        />
      }
    >
      <Table
        size="small"
        rowKey="key"
        loading={loading}
        pagination={false}
        columns={columns}
        dataSource={payoutRows(view)}
        scroll={{ x: 'max-content' }}
      />
      {view && view.lines.length > 0 && (
        <Text type="secondary" style={{ display: 'block', marginTop: 8, fontSize: 12 }}>
          Planned amounts count toward CTC. Changing what a month pays does not change CTC.
        </Text>
      )}

      <Modal
        open={Boolean(editing)}
        title={editing ? `${editing.line.componentName} · ${formatMonth(editing.period)}` : ''}
        onCancel={() => setEditing(null)}
        footer={[
          editing?.changed && (
            <Button key="reset" disabled={saving} onClick={() => save(null)}>
              Back to planned
            </Button>
          ),
          <Button key="cancel" onClick={() => setEditing(null)}>
            Cancel
          </Button>,
          <Button key="save" type="primary" loading={saving} disabled={!amountValid} onClick={() => save(amount)}>
            Save
          </Button>,
        ]}
      >
        {editing && (
          <Space direction="vertical" style={{ width: '100%' }}>
            <Text>
              Planned: {formatMoney(editing.planned)}. Only {formatMonth(editing.period)} changes; CTC stays the same.
            </Text>
            <Input
              aria-label="Amount to pay"
              prefix="₹"
              value={amount}
              status={amount !== '' && !amountValid ? 'error' : undefined}
              onChange={(e) => setAmount(e.target.value)}
              onPressEnter={() => amountValid && save(amount)}
            />
            {editing.status === 'IN_RUN' && (
              <Text type="warning">This month is in a computed pay run. Compute the run again to pay the new amount.</Text>
            )}
          </Space>
        )}
      </Modal>
    </Card>
  );
}

BonusPayoutsPanel.propTypes = {
  employeeId: PropTypes.string.isRequired,
};
