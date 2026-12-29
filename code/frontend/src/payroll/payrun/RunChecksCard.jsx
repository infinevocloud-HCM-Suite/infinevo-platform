import PropTypes from 'prop-types';
import { Card, List, Tag, Typography, Space, theme } from 'antd';
import { CheckCircleOutlined, WarningOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router-dom';

const { Text, Link } = Typography;

const CHECK_LABELS = {
  CLAIM_WAITING: 'Claims waiting for approval',
  CLAIM_PAID_LATER: 'Approved claims pushed to a later month',
  LEAVER_NO_SETTLEMENT: 'Leavers with no settlement',
  REVISION_AFTER_MONTH: 'Salary revisions dated after this month',
  PAID_LAST_MONTH_SKIPPED_NOW: 'Paid last month, skipped now',
  JOINER_NO_SALARY: 'New joiners with no salary structure',
  JOINER_NO_BANK: 'New joiners with no bank details',
  LARGE_CHANGE: 'Large net-pay changes',
  NEGATIVE_NET: 'Negative net pay',
  TDS_SUGGESTION_PENDING: 'TDS figure has a newer suggestion',
};

const LINK_LABELS = {
  '/approvals': 'Open approvals inbox',
  '/payroll/claims': 'Open claims',
  '/payroll/settlements/new': 'Start settlement',
  '/employees': 'Open employees',
  '#lines': 'View lines below',
};

function formatAmount(amount) {
  if (amount === null || amount === undefined) return null;
  const val = typeof amount === 'object' ? amount.amount : amount;
  if (val === null || val === undefined) return null;
  const num = Number(val);
  return Number.isFinite(num)
    ? `₹${num.toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
    : null;
}

export function RunChecksCard({ checks, loading = false, onOpenLines }) {
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const list = Array.isArray(checks) ? checks : [];

  const handleLink = (link) => {
    if (!link) return;
    if (link === '#lines') {
      onOpenLines?.();
      return;
    }
    navigate(link);
  };

  return (
    <Card
      title={
        <Space>
          {list.length === 0 ? (
            <CheckCircleOutlined style={{ color: token.colorSuccess }} />
          ) : (
            <WarningOutlined style={{ color: token.colorWarning }} />
          )}
          <span>Check before you run</span>
        </Space>
      }
      variant="borderless"
      loading={loading}
      style={{ marginBottom: 24 }}
      data-testid="run-checks-card"
    >
      {list.length === 0 ? (
        <Tag color="success" data-testid="run-checks-empty">
          Nothing to check
        </Tag>
      ) : (
        <List
          size="small"
          dataSource={list}
          renderItem={(check) => {
            const amt = formatAmount(check.amount);
            return (
              <List.Item
                key={check.code}
                data-testid={`run-check-${check.code}`}
                actions={[
                  check.link ? (
                    <Link key="action" onClick={() => handleLink(check.link)}>
                      {LINK_LABELS[check.link] || 'Fix'}
                    </Link>
                  ) : null,
                ].filter(Boolean)}
              >
                <div style={{ width: '100%' }}>
                  <Space wrap>
                    <Text strong>{CHECK_LABELS[check.code] || check.code}</Text>
                    <Tag color="warning">{check.count}</Tag>
                    {amt && <Text type="secondary">{amt}</Text>}
                  </Space>
                  {Array.isArray(check.items) && check.items.length > 0 && (
                    <div style={{ marginTop: 4 }}>
                      <Text type="secondary" style={{ fontSize: 12 }}>
                        {check.items
                          .map((i) => {
                            const who = [i.employee_number, i.employee_name].filter(Boolean).join(' · ');
                            return i.detail ? `${who} (${i.detail})` : who;
                          })
                          .join(', ')}
                      </Text>
                    </div>
                  )}
                </div>
              </List.Item>
            );
          }}
        />
      )}
    </Card>
  );
}

RunChecksCard.propTypes = {
  checks: PropTypes.arrayOf(
    PropTypes.shape({
      code: PropTypes.string.isRequired,
      when: PropTypes.string,
      count: PropTypes.number.isRequired,
      amount: PropTypes.oneOfType([
        PropTypes.number,
        PropTypes.string,
        PropTypes.shape({ amount: PropTypes.oneOfType([PropTypes.number, PropTypes.string]) }),
      ]),
      items: PropTypes.arrayOf(
        PropTypes.shape({
          employee_number: PropTypes.string,
          employee_name: PropTypes.string,
          detail: PropTypes.string,
        })
      ),
      link: PropTypes.string,
    })
  ),
  loading: PropTypes.bool,
  onOpenLines: PropTypes.func,
};
