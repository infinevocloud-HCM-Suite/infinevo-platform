import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { Button, Card, Descriptions, Result, Skeleton, Space, Tag, Typography } from 'antd';
import { NotFound } from '@shell/screens';
import { claimService } from './claimService.js';
import { claimStatus, formatAmount } from './claimLabels.js';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { resolveBackTarget } from '@shared/ui/listView.js';

const { Text } = Typography;

const show = (v) => (v === null || v === undefined || v === '' ? EMPTY : String(v));

/**
 * Every field of a claim response, shared by the officer detail and the `/me` panel (DEBT-026).
 * The approval link is the officer's: an employee does not open approval instances.
 */
export function ClaimDescriptions({ claim, showApprovalLink = false, showEmployee = true }) {
  const status = claimStatus(claim.status);
  const [openingReceipt, setOpeningReceipt] = useState(false);
  const [receiptError, setReceiptError] = useState(null);

  const handleOpenReceipt = async () => {
    if (!claim.document_id || openingReceipt) return;
    setOpeningReceipt(true);
    setReceiptError(null);
    try {
      const { url } = await claimService.receiptLink(claim.document_id);
      if (url) {
        window.open(url, '_blank', 'noopener,noreferrer');
      }
    } catch (err) {
      setReceiptError(readError(err, 'Could not open the receipt').message);
    } finally {
      setOpeningReceipt(false);
    }
  };

  return (
    <Descriptions bordered column={1} size="small">
      {showEmployee && (
        <Descriptions.Item label="Employee">
          {show(claim.employee_name)}
        </Descriptions.Item>
      )}
      <Descriptions.Item label="Component">
        {show(claim.component_name)}
        {claim.component_code && (
          <Text type="secondary" style={{ marginLeft: 8 }}>
            {claim.component_code}
          </Text>
        )}
      </Descriptions.Item>
      <Descriptions.Item label="Limit">{formatAmount(claim.max_limit)}</Descriptions.Item>
      <Descriptions.Item label="Requested">{formatAmount(claim.requested_amount)}</Descriptions.Item>
      <Descriptions.Item label="Approved">{formatAmount(claim.approved_amount)}</Descriptions.Item>
      <Descriptions.Item label="Bill date">{formatDate(claim.bill_date)}</Descriptions.Item>
      <Descriptions.Item label="Description">{show(claim.description)}</Descriptions.Item>
      <Descriptions.Item label="Status">
        <Space>
          <Tag color={status.color}>{status.label}</Tag>
          {showApprovalLink && claim.status === 'SUBMITTED' && claim.approval_instance_id && (
            <Link to={`/approvals/${claim.approval_instance_id}`}>Open the approval</Link>
          )}
        </Space>
      </Descriptions.Item>
      <Descriptions.Item label="Remarks">{show(claim.remarks)}</Descriptions.Item>
      <Descriptions.Item label="Posted period">{show(claim.posted_period)}</Descriptions.Item>
      <Descriptions.Item label="Document">
        {claim.document_id ? (
          <Space direction="vertical" size={2}>
            <Button
              type="link"
              size="small"
              style={{ padding: 0, height: 'auto' }}
              loading={openingReceipt}
              onClick={handleOpenReceipt}
            >
              View receipt
            </Button>
            {receiptError && <Text type="danger">{receiptError}</Text>}
          </Space>
        ) : (
          EMPTY
        )}
      </Descriptions.Item>
      <Descriptions.Item label="Approval">{show(claim.approval_instance_id)}</Descriptions.Item>
      <Descriptions.Item label="Pay input">{show(claim.pay_input_id)}</Descriptions.Item>
      <Descriptions.Item label="Approved by">{show(claim.approved_by_name)}</Descriptions.Item>
      <Descriptions.Item label="Approved on">{formatDate(claim.approved_at)}</Descriptions.Item>
      <Descriptions.Item label="Created on">{formatDate(claim.created_at)}</Descriptions.Item>
      <Descriptions.Item label="Updated on">{formatDate(claim.updated_at)}</Descriptions.Item>
      <Descriptions.Item label="Claim id">{show(claim.id)}</Descriptions.Item>
    </Descriptions>
  );
}

ClaimDescriptions.propTypes = {
  claim: PropTypes.object.isRequired,
  showApprovalLink: PropTypes.bool,
  showEmployee: PropTypes.bool,
};

/** `/payroll/claims/:id` (W-47.4 §5): reached from the list and from the approvals inbox. */
export function ClaimDetail() {
  const { id } = useParams();
  const navigate = useNavigate();
  const location = useLocation();
  const backTo = resolveBackTarget(location.state?.from, ['/payroll/claims', '/approvals'], '/payroll/claims');
  const backLabel = backTo.startsWith('/approvals') ? 'Approvals' : 'Claims';
  const [claim, setClaim] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setClaim(await claimService.get(id));
    } catch (err) {
      setClaim(null);
      setError(readError(err, 'Could not load the claim'));
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => {
    load();
  }, [load]);

  if (loading) {
    return (
      <Card variant="borderless">
        <Skeleton active paragraph={{ rows: 8 }} />
      </Card>
    );
  }

  if (error?.status === 404) {
    return <NotFound />;
  }

  if (error) {
    return (
      <Result
        status="error"
        title="Could not load the claim"
        subTitle={error.message}
        extra={
          <Button type="primary" className="btn-spring" onClick={load}>
            Retry
          </Button>
        }
      />
    );
  }

  return (
    <div className="saas-page-container fadeSlideUp" style={{ padding: 24, maxWidth: 900, margin: '0 auto' }}>
      <PageHeader
        title="Reimbursement claim"
        subtitle={claim?.employee_name ? `${claim.employee_name} · ${claim.component_name || ''}` : undefined}
        onBack={() => navigate(backTo)}
        backLabel={backLabel}
      />
      <Card variant="borderless" className="saas-card">
        <ClaimDescriptions claim={claim} showApprovalLink />
      </Card>
    </div>
  );
}
