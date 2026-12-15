import { useCallback, useEffect, useRef, useState } from 'react';
import PropTypes from 'prop-types';
import dayjs from 'dayjs';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { Button, Card, Descriptions, Modal, Result, Skeleton, Space, Tag, Timeline, Typography } from 'antd';
import { NotFound } from '@shell/screens';
import { claimService } from './claimService.js';
import { claimStatus, formatAmount } from './claimLabels.js';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { resolveBackTarget } from '@shared/ui/listView.js';

const { Text } = Typography;

const show = (v) => (v === null || v === undefined || v === '' ? EMPTY : String(v));

const TRAIL_DECISIONS = {
  APPROVED: { color: 'green', label: 'Approved' },
  REJECTED: { color: 'red', label: 'Rejected' },
};
const PENDING_DECISION = { color: 'blue', label: 'Pending' };

/**
 * Claim detail fields and Approval Trail, shared by the officer detail and the `/me` panel (DEBT-026).
 * The approval link is the officer's: an employee does not open approval instances.
 */
export function ClaimDescriptions({ claim, showApprovalLink = false, showEmployee = true }) {
  const status = claimStatus(claim.status);
  const [openingReceipt, setOpeningReceipt] = useState(false);
  const [receiptError, setReceiptError] = useState(null);
  const [trailSteps, setTrailSteps] = useState([]);
  const [trailLoading, setTrailLoading] = useState(false);
  const [preview, setPreview] = useState({ open: false, url: null, filename: '', contentType: '' });
  const previewUrlRef = useRef(null);

  useEffect(() => () => {
    if (previewUrlRef.current) {
      URL.revokeObjectURL(previewUrlRef.current);
      previewUrlRef.current = null;
    }
  }, []);

  useEffect(() => {
    const instanceId = claim?.approval_instance_id;
    if (!instanceId || typeof claimService.approvalHistory !== 'function') {
      setTrailSteps([]);
      setTrailLoading(false);
      return undefined;
    }
    let cancelled = false;
    setTrailLoading(true);
    claimService
      .approvalHistory(instanceId)
      .then((res) => {
        if (!cancelled) {
          setTrailSteps(Array.isArray(res?.steps) ? res.steps : []);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setTrailSteps([]);
        }
      })
      .finally(() => {
        if (!cancelled) {
          setTrailLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [claim?.approval_instance_id]);

  const closePreview = () => {
    if (previewUrlRef.current) {
      URL.revokeObjectURL(previewUrlRef.current);
      previewUrlRef.current = null;
    }
    setPreview({ open: false, url: null, filename: '', contentType: '' });
  };

  const handleDownloadPreview = () => {
    if (!preview.url) return;
    const link = document.createElement('a');
    link.href = preview.url;
    link.download = preview.filename || 'receipt';
    document.body.appendChild(link);
    link.click();
    link.remove();
  };

  const handleOpenReceipt = async () => {
    if (!claim.document_id || openingReceipt) return;
    setOpeningReceipt(true);
    setReceiptError(null);
    try {
      const { blob, filename, contentType } = await claimService.fetchReceiptBlob(claim.document_id);
      if (previewUrlRef.current) {
        URL.revokeObjectURL(previewUrlRef.current);
      }
      const objectUrl = URL.createObjectURL(blob);
      previewUrlRef.current = objectUrl;
      setPreview({
        open: true,
        url: objectUrl,
        filename: filename || 'Payment receipt',
        contentType: contentType || blob?.type || '',
      });
    } catch (err) {
      setReceiptError(readError(err, 'Could not open the receipt').message);
    } finally {
      setOpeningReceipt(false);
    }
  };

  return (
    <Space direction="vertical" size="middle" style={{ width: '100%' }}>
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
        <Descriptions.Item label="Approved by">
          {claim.approved_by_name
            ? show(claim.approved_by_name)
            : claim.status === 'SUBMITTED'
              ? <Text type="secondary">Pending approval</Text>
              : EMPTY}
        </Descriptions.Item>
        <Descriptions.Item label="Approved on">{formatDate(claim.approved_at)}</Descriptions.Item>
        <Descriptions.Item label="Created on">{formatDate(claim.created_at)}</Descriptions.Item>
        <Descriptions.Item label="Updated on">{formatDate(claim.updated_at)}</Descriptions.Item>
      </Descriptions>

      {claim.approval_instance_id && (
        <Card type="inner" variant="borderless" title="Approval Trail">
          {trailLoading ? (
            <Skeleton active paragraph={{ rows: 2 }} />
          ) : trailSteps.length > 0 ? (
            <Timeline
              items={trailSteps.map((step) => {
                const decision = TRAIL_DECISIONS[step.decision] || PENDING_DECISION;
                const by = step.assigneeName
                  ? (step.assigneeRoleName
                      ? `by ${step.assigneeName} (on behalf of role ${step.assigneeRoleName})`
                      : `by ${step.assigneeName}`)
                  : (step.assigneeRoleName ? `Pending by ${step.assigneeRoleName}` : null);
                const when = step.decidedAt ? dayjs(step.decidedAt).format('D MMM YYYY, HH:mm') : null;
                return {
                  key: step.stepId || String(step.stepIndex),
                  color: decision.color,
                  children: (
                    <>
                      <Text strong>{`Step ${(step.stepIndex ?? 0) + 1} — ${decision.label}`}</Text>
                      <br />
                      <Text type="secondary">
                        {[by, when].filter(Boolean).join(' · ') || 'Awaiting decision'}
                      </Text>
                      {step.comment && (
                        <p style={{ margin: '4px 0 0 0', fontStyle: 'italic' }}>
                          &ldquo;{step.comment}&rdquo;
                        </p>
                      )}
                    </>
                  ),
                };
              })}
            />
          ) : (
            <Text type="secondary">No approval steps recorded.</Text>
          )}
        </Card>
      )}

      <Modal
        open={preview.open}
        title={preview.filename || 'Payment receipt'}
        onCancel={closePreview}
        width={760}
        destroyOnClose
        footer={[
          <Button key="download" type="primary" onClick={handleDownloadPreview}>
            Download
          </Button>,
          <Button key="close" onClick={closePreview}>
            Close
          </Button>,
        ]}
      >
        {preview.url && preview.contentType.startsWith('image/') ? (
          <img
            src={preview.url}
            alt={preview.filename || 'Payment receipt'}
            style={{ maxWidth: '100%', maxHeight: '70vh', display: 'block', margin: '0 auto' }}
          />
        ) : preview.url && preview.contentType === 'application/pdf' ? (
          <iframe
            src={preview.url}
            title={preview.filename || 'Payment receipt'}
            style={{ width: '100%', height: '70vh', border: 'none' }}
          />
        ) : (
          <Text type="secondary">
            Preview is not available for this file type. Click Download to save it.
          </Text>
        )}
      </Modal>
    </Space>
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
