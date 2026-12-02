import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Link } from 'react-router-dom';
import { Button, Empty, Skeleton, Space, Typography, theme } from 'antd';
import { PrinterOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { formatDate } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { settlementService } from './settlementService.js';
import { STATEMENT_PRINT_CSS, SettlementStatement } from './SettlementStatement.jsx';

const { Text } = Typography;

/**
 * The leaver's own settlement statement (W-90 §2 decision 9), read from `GET /api/v1/me/settlement`
 * and shown read-only, with a link to the final payslip once the pay run exists.
 *
 * The server answers `404` when there is nothing to show (no settlement, or one not yet approved);
 * that is not an error here. As the `/me/settlement` page it says so in words; with
 * `hideWhenEmpty` it renders nothing, for a place that only wants the statement when there is one.
 */
export function MySettlement({ hideWhenEmpty = false }) {
  const { token } = theme.useToken();
  const canRead = useCan('payroll.settlement.read_own');

  const [settlement, setSettlement] = useState(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      setSettlement(await settlementService.own());
    } catch (err) {
      setSettlement(null);
      setLoadError(readError(err, 'Could not load your final settlement'));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (canRead) load();
  }, [canRead, load]);

  if (!canRead) return null;

  if (loading) {
    return hideWhenEmpty ? null : <Skeleton active paragraph={{ rows: 6 }} />;
  }

  if (loadError) {
    return <LoadError title="Could not load your final settlement" error={loadError} onRetry={load} />;
  }

  if (!settlement) {
    if (hideWhenEmpty) return null;
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="You have no final settlement." />;
  }

  return (
    <div data-testid="my-settlement">
      <style>{STATEMENT_PRINT_CSS}</style>
      <div
        className="no-print"
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          flexWrap: 'wrap',
          gap: token.marginSM,
          marginBottom: token.marginSM,
        }}
      >
        <Space size={token.marginXS} wrap>
          <StatusTag status={settlement.status} />
          {settlement.status === 'PAID' ? (
            <Text>Paid on {formatDate(settlement.paidAt)}.</Text>
          ) : (
            <Text type="secondary">Approved. It is paid with your final payslip.</Text>
          )}
        </Space>
        <Space wrap>
          {settlement.status === 'PAID' && settlement.payRunId && (
            <Link to={`/me/payslips/${encodeURIComponent(settlement.payRunId)}`}>View final payslip</Link>
          )}
          <Button icon={<PrinterOutlined />} onClick={() => window.print()}>
            Print statement
          </Button>
        </Space>
      </div>
      <SettlementStatement settlement={settlement} internal={false} showHeader />
    </div>
  );
}

MySettlement.propTypes = {
  hideWhenEmpty: PropTypes.bool,
};

export default MySettlement;
