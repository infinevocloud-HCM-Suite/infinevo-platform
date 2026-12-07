import PropTypes from 'prop-types';
import { Space, Typography, theme } from 'antd';

const { Text } = Typography;

/**
 * The row above a tab of Payroll → Payees and bills: how many rows the tab lists, and its buttons. The tabs share the
 * one page header of PayeesAndBillsPage, so a tab carries no header of its own.
 */
export function TabToolbar({ count, noun, actions }) {
  const { token } = theme.useToken();
  return (
    <div
      style={{
        display: 'flex',
        flexWrap: 'wrap',
        alignItems: 'center',
        justifyContent: 'space-between',
        gap: token.marginSM,
        marginBottom: token.margin,
      }}
    >
      <Text type="secondary" data-testid="tab-count">
        {count === undefined || count === null ? '' : `${count} ${noun}${count === 1 ? '' : 's'}`}
      </Text>
      {actions && <Space wrap>{actions}</Space>}
    </div>
  );
}

TabToolbar.propTypes = {
  count: PropTypes.number,
  noun: PropTypes.string.isRequired,
  actions: PropTypes.node,
};
