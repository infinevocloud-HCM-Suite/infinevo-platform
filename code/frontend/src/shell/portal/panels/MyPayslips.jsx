import { MoneyText } from '../../../shared/ui/MoneyText.jsx';
import { useCallback, useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Button, Card, Empty, Result, Space, Table, theme } from 'antd';
import { DollarOutlined } from '@ant-design/icons';
import { portalService } from '../portalService.js';
import { formatPeriod } from '../PayslipPage.jsx';
import { formatDate } from '../../../shared/ui/format.js';
import { buildReturnUrl, parsePositiveInt, useRowFocus } from '../../../shared/ui/listView.js';

const PAGE_SIZE = 12;

/**
 * The caller's paid payslips (D-74), read from GET /api/v1/me/payslips: a Spring page of
 * PayslipSummaryResponse{payrun_id, period, paid_on, net_pay}. View opens /me/payslips/:payrunId.
 */
export function MyPayslips() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const { token } = theme.useToken();
  const uiPage = parsePositiveInt(searchParams.get('page'), 1);
  const page = uiPage - 1;
  const focusId = searchParams.get('focus') || null;
  const setView = useCallback(
    (changes) => {
      const next = { page: uiPage, focus: focusId, ...changes };
      const out = {};
      if (next.page > 1) out.page = String(next.page);
      if (next.focus) out.focus = next.focus;
      setSearchParams(out, { replace: true });
    },
    [uiPage, focusId, setSearchParams]
  );

  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setResult(await portalService.getPayslips(page, PAGE_SIZE));
    } catch (err) {
      setError(err?.message || 'Failed to load payslips');
    } finally {
      setLoading(false);
    }
  }, [page]);

  useEffect(() => {
    load();
  }, [load]);

  const rows = Array.isArray(result?.content) ? result.content : [];
  const total = result?.totalElements ?? rows.length;
  const size = result?.size || PAGE_SIZE;
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, rows);

  const columns = [
    { title: 'Period', dataIndex: 'period', key: 'period', render: (period) => formatPeriod(period) },
    { title: 'Paid on', dataIndex: 'paid_on', key: 'paid_on', render: (paidOn) => formatDate(paidOn) },
    {
      title: 'Net pay',
      dataIndex: 'net_pay',
      key: 'net_pay',
      align: 'right',
      render: (netPay) => <MoneyText value={netPay} />,
    },
    {
      title: 'Actions',
      key: 'view',
      align: 'right',
      render: (_, row) => (
        <Button
          size="small"
          className="btn-spring"
          onClick={() =>
            navigate(`/me/payslips/${encodeURIComponent(row.payrun_id)}`, {
              state: {
                from: buildReturnUrl('/me/payslips', {
                  ...(uiPage > 1 ? { page: String(uiPage) } : {}),
                  focus: row.payrun_id,
                }),
              },
            })
          }
        >
          View
        </Button>
      ),
    },
  ];

  let body;
  if (error) {
    body = (
      <Result
        status="error"
        title="Unable to load payslips"
        subTitle={error}
        extra={
          <Button type="primary" onClick={load}>
            Retry
          </Button>
        }
      />
    );
  } else if (!loading && rows.length === 0) {
    body = <Empty description="No payslips yet." />;
  } else {
    body = (
      <Table
        className="saas-table"
        rowKey="payrun_id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        rowClassName={(row) => rowClassName(row, 'payrun_id')}
        onRow={(row) => ({
          ref: rowRefFor(row.payrun_id),
        })}
        pagination={
          total > size
            ? {
                current: (result?.number ?? page) + 1,
                pageSize: size,
                total,
                showSizeChanger: false,
                onChange: (next) => setView({ page: next, focus: null }),
              }
            : false
        }
      />
    );
  }

  return (
    <Card
      variant="borderless"
      className="saas-card fadeSlideUp"
      title={
        <Space>
          <DollarOutlined style={{ color: token.colorPrimary }} />
          <span>My Payslips</span>
        </Space>
      }
      style={{ borderRadius: token.borderRadiusLG }}
      data-testid="panel-payslips"
    >
      {body}
    </Card>
  );
}

export default MyPayslips;
