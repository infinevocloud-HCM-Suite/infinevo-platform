import PropTypes from 'prop-types';
import { Button, Input, Select, Space, Typography, theme } from 'antd';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import { MONTH_NAMES, payoutTotal, splitTotal } from './payoutFrequency.js';

const { Text } = Typography;

/**
 * The payout months of a variable earning line (W-124.1): a month and an amount per payout, and a
 * yearly total. Typing the total splits it equally over the months; changing a month's amount
 * changes the total. Controlled through `value` / `onChange` by a Form.Item.
 */
export function PayoutEditor({ value, onChange, label, testId }) {
  const { token } = theme.useToken();
  const payouts = value || [];
  const used = new Set(payouts.map((p) => p.month));
  const total = payoutTotal(payouts);

  const update = (next) => onChange?.(next);
  const setRow = (index, patch) => update(payouts.map((p, i) => (i === index ? { ...p, ...patch } : p)));
  const removeRow = (index) => update(payouts.filter((_, i) => i !== index));
  const addRow = () => {
    const month = [...Array(12).keys()].map((i) => i + 1).find((m) => !used.has(m));
    if (month) update([...payouts, { month, amount: '' }]);
  };
  const setTotal = (text) => {
    if (text === '' || !Number.isFinite(Number(text))) return;
    update(splitTotal(payouts.map((p) => p.month), text).map((r, i) => ({ ...payouts[i], ...r })));
  };

  return (
    <div data-testid={testId} style={{ background: token.colorFillQuaternary, padding: 8, borderRadius: token.borderRadius }}>
      <Text type="secondary" style={{ fontSize: 12 }}>
        {label} · paid in the months below, no waiting period
      </Text>
      {payouts.map((p, i) => (
        <Space key={`${p.month}-${i}`} style={{ display: 'flex', marginTop: 6 }} align="center">
          <Select
            aria-label={`Payout month ${i + 1}`}
            style={{ width: 90 }}
            value={p.month}
            onChange={(month) => setRow(i, { month, payAmount: undefined, payPeriod: undefined })}
            options={MONTH_NAMES.map((name, m) => ({
              value: m + 1,
              label: name,
              disabled: used.has(m + 1) && m + 1 !== p.month,
            }))}
          />
          <Input
            aria-label={`Amount in ${MONTH_NAMES[p.month - 1]}`}
            style={{ width: 140 }}
            prefix="₹"
            value={p.amount}
            status={p.amount !== '' && !Number.isFinite(Number(p.amount)) ? 'error' : undefined}
            onChange={(e) => setRow(i, { amount: e.target.value })}
          />
          {p.payAmount != null && p.payPeriod && (
            <Text type="secondary" style={{ fontSize: 12 }}>
              {MONTH_NAMES[p.month - 1]} {p.payPeriod.slice(0, 4)} pays ₹{Number(p.payAmount).toLocaleString('en-IN')}
            </Text>
          )}
          <Button
            type="text"
            size="small"
            aria-label={`Remove ${MONTH_NAMES[p.month - 1]}`}
            icon={<DeleteOutlined />}
            disabled={payouts.length <= 1}
            onClick={() => removeRow(i)}
          />
        </Space>
      ))}
      <Space style={{ display: 'flex', marginTop: 6 }} align="center" wrap>
        <Button size="small" type="dashed" icon={<PlusOutlined />} onClick={addRow} disabled={payouts.length >= 12}>
          Add month
        </Button>
        <Text type="secondary">Yearly total</Text>
        <Input
          key={total}
          aria-label="Yearly total"
          style={{ width: 140 }}
          prefix="₹"
          defaultValue={total ? total.toFixed(2) : ''}
          onBlur={(e) => setTotal(e.target.value)}
          onPressEnter={(e) => setTotal(e.target.value)}
        />
      </Space>
    </div>
  );
}

PayoutEditor.propTypes = {
  value: PropTypes.arrayOf(
    PropTypes.shape({
      month: PropTypes.number.isRequired,
      amount: PropTypes.oneOfType([PropTypes.string, PropTypes.number]),
      payAmount: PropTypes.oneOfType([PropTypes.string, PropTypes.number]),
      payPeriod: PropTypes.string,
    })
  ),
  onChange: PropTypes.func,
  label: PropTypes.string.isRequired,
  testId: PropTypes.string,
};
