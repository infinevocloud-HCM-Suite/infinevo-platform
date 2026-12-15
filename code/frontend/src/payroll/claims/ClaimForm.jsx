import { useCallback, useEffect, useRef, useState } from 'react';
import PropTypes from 'prop-types';
import dayjs from 'dayjs';
import { Formik } from 'formik';
import * as Yup from 'yup';
import { Alert, Button, DatePicker, Drawer, Form, Input, InputNumber, Result, Select, Space, Upload } from 'antd';
import { UploadOutlined } from '@ant-design/icons';
import { claimService } from './claimService.js';
import { compareAmounts, formatAmount, toAmountString } from './claimLabels.js';
import { readError } from '../tax/apiError.js';

const DESCRIPTION_MAX = 500;
const MAX_RECEIPT_BYTES = 10 * 1024 * 1024;
const ACCEPTED_RECEIPT_TYPES = '.pdf,.png,.jpg,.jpeg';

// A 400's fieldErrors may name the wire field or its Java name; both land on the same field.
const FIELD_OF = {
  reimbursement_id: 'reimbursement_id',
  reimbursementId: 'reimbursement_id',
  requested_amount: 'requested_amount',
  requestedAmount: 'requested_amount',
  bill_date: 'bill_date',
  billDate: 'bill_date',
  description: 'description',
  document_id: 'document_id',
  documentId: 'document_id',
};

const isFuture = (day) => Boolean(day) && dayjs(day).isAfter(dayjs(), 'day');

const INITIAL = {
  reimbursement_id: undefined,
  requested_amount: null,
  bill_date: null,
  description: '',
  document_id: null,
};

const isAllowedReceipt = (file) => {
  const name = (file?.name || '').toLowerCase();
  const validExt = ['.pdf', '.png', '.jpg', '.jpeg'].some((ext) => name.endsWith(ext));
  const validMime = ['application/pdf', 'image/png', 'image/jpeg'].includes(file?.type);
  return validExt || validMime;
};

// Money stays text throughout: the checks below compare decimal digits, never floats.
export const claimSchema = Yup.object({
  reimbursement_id: Yup.string().required('Choose what you are claiming for'),
  requested_amount: Yup.mixed()
    .nullable()
    .test('required', 'Enter the amount', (v) => v !== null && v !== undefined && v !== '')
    .test('decimals', 'At most two decimals', (v) => v === null || v === undefined || v === '' || Boolean(toAmountString(v)))
    .test(
      'min',
      'The amount must be at least 0.01',
      (v) => !toAmountString(v) || compareAmounts(toAmountString(v), '0.01') !== -1
    ),
  bill_date: Yup.mixed()
    .nullable()
    .test('required', 'Choose the bill date', (v) => Boolean(v))
    .test('future', 'The bill date cannot be in the future', (v) => !isFuture(v)),
  description: Yup.string().max(DESCRIPTION_MAX, `At most ${DESCRIPTION_MAX} characters`),
  document_id: Yup.string().nullable().required('Upload a payment receipt'),
});

/**
 * "New claim" drawer (W-47.4 §5, W-35.1 §4). The amount is sent as text with two decimals; a
 * claim above the component's `max_limit` shows a warning but is not blocked. No receipt upload
 * (§ 13 decision 2): `document_id` is sent as null until the follow-up ticket gives it a control.
 */
export function ClaimForm({ open, onClose, onSubmitted, claim = null }) {
  const [components, setComponents] = useState([]);
  const [loadError, setLoadError] = useState(null);
  const [loadingComponents, setLoadingComponents] = useState(false);
  const [submitError, setSubmitError] = useState(null);
  const [fileList, setFileList] = useState([]);
  const [uploading, setUploading] = useState(false);
  const [receiptError, setReceiptError] = useState(null);
  const inFlight = useRef(false);

  const loadComponents = useCallback(async () => {
    setLoadingComponents(true);
    setLoadError(null);
    try {
      const rows = await claimService.components();
      setComponents(Array.isArray(rows) ? rows : []);
    } catch (err) {
      setComponents([]);
      setLoadError(readError(err, 'Could not load the reimbursement components').message);
    } finally {
      setLoadingComponents(false);
    }
  }, []);

  useEffect(() => {
    if (!open) return;
    setSubmitError(null);
    setReceiptError(null);
    setUploading(false);
    loadComponents();

    if (claim?.document_id) {
      let active = true;
      setFileList([
        {
          uid: claim.document_id,
          name: 'Attached receipt',
          status: 'done',
          documentId: claim.document_id,
        },
      ]);
      claimService
        .getDocument?.(claim.document_id)
        .then((doc) => {
          const filename = doc?.originalFilename || doc?.fileName || doc?.filename;
          if (active && filename) {
            setFileList([
              {
                uid: claim.document_id,
                name: filename,
                status: 'done',
                documentId: claim.document_id,
              },
            ]);
          }
        })
        .catch(() => {});
      return () => {
        active = false;
      };
    }
    setFileList([]);
    return undefined;
  }, [open, claim?.document_id, loadComponents]);

  const handleSubmit = async (values, { setSubmitting, setErrors }) => {
    if (inFlight.current) return;
    inFlight.current = true;
    setSubmitError(null);
    try {
      const payload = {
        reimbursement_id: values.reimbursement_id,
        requested_amount: toAmountString(values.requested_amount),
        bill_date: dayjs(values.bill_date).format('YYYY-MM-DD'),
        description: values.description?.trim() || null,
        document_id: values.document_id || null,
      };
      const result = claim?.id
        ? await claimService.updateOwn(claim.id, payload)
        : await claimService.submit(payload);
      onSubmitted?.(result);
      onClose?.();
    } catch (err) {
      const { message, fieldErrors } = readError(
        err,
        claim?.id ? 'The claim could not be updated' : 'The claim could not be submitted'
      );
      const mapped = {};
      Object.entries(fieldErrors || {}).forEach(([key, msg]) => {
        if (FIELD_OF[key]) mapped[FIELD_OF[key]] = String(msg);
      });
      if (Object.keys(mapped).length > 0) setErrors(mapped);
      setSubmitError(message);
    } finally {
      inFlight.current = false;
      setSubmitting(false);
    }
  };

  return (
    <Drawer title={claim ? "Edit claim" : "New claim"} open={open} onClose={onClose} width={480} destroyOnClose>
      {loadError ? (
        <Result
          status="error"
          title="Could not load the components"
          subTitle={loadError}
          extra={
            <Button type="primary" onClick={loadComponents}>
              Retry
            </Button>
          }
        />
      ) : (
        <Formik
          initialValues={
            claim
              ? {
                  reimbursement_id: claim.reimbursement_id,
                  requested_amount: claim.requested_amount,
                  bill_date: claim.bill_date ? dayjs(claim.bill_date) : null,
                  description: claim.description || '',
                  document_id: claim.document_id ?? null,
                }
              : INITIAL
          }
          validationSchema={claimSchema}
          onSubmit={handleSubmit}
        >
          {({ values, errors, touched, setFieldValue, setFieldTouched, handleSubmit: formikSubmit, isSubmitting }) => {
            const component = components.find((c) => c.id === values.reimbursement_id);
            const overLimit =
              component?.max_limit !== null &&
              component?.max_limit !== undefined &&
              compareAmounts(values.requested_amount, component.max_limit) === 1;
            const fieldStatus = (name) => (touched[name] && errors[name] ? 'error' : '');
            const fieldHelp = (name) => (touched[name] && errors[name]) || undefined;
            return (
              <Form layout="vertical" onFinish={formikSubmit} disabled={isSubmitting}>
                {submitError && (
                  <Alert type="error" showIcon message={submitError} style={{ marginBottom: 16 }} />
                )}
                {!loadingComponents && components.length === 0 && (
                  <Alert
                    type="warning"
                    showIcon
                    data-testid="no-components-warning"
                    message="No reimbursement components are available for claims. Please contact your administrator."
                    style={{ marginBottom: 16 }}
                  />
                )}
                <Form.Item
                  label="Component"
                  required
                  validateStatus={fieldStatus('reimbursement_id')}
                  help={fieldHelp('reimbursement_id')}
                >
                  <Select
                    aria-label="Component"
                    loading={loadingComponents}
                    placeholder={
                      !loadingComponents && components.length === 0
                        ? 'No components available'
                        : 'Choose a component'
                    }
                    value={values.reimbursement_id}
                    options={components.map((c) => ({ value: c.id, label: c.name }))}
                    onChange={(v) => setFieldValue('reimbursement_id', v)}
                    onBlur={() => setFieldTouched('reimbursement_id', true)}
                    disabled={components.length === 0}
                  />
                </Form.Item>
                <Form.Item
                  label="Amount"
                  required
                  validateStatus={fieldStatus('requested_amount')}
                  help={fieldHelp('requested_amount')}
                >
                  <InputNumber
                    aria-label="Amount"
                    stringMode
                    min="0.01"
                    precision={2}
                    value={values.requested_amount}
                    onChange={(v) => setFieldValue('requested_amount', v)}
                    onBlur={() => setFieldTouched('requested_amount', true)}
                    style={{ width: '100%' }}
                    placeholder="0.00"
                  />
                </Form.Item>
                {overLimit && (
                  <Alert
                    type="warning"
                    showIcon
                    data-testid="over-limit"
                    message={`Above the limit of ${formatAmount(component.max_limit)} for this component. You can still submit.`}
                    style={{ marginBottom: 16 }}
                  />
                )}
                <Form.Item
                  label="Bill date"
                  required
                  validateStatus={fieldStatus('bill_date')}
                  help={fieldHelp('bill_date')}
                >
                  <DatePicker
                    aria-label="Bill date"
                    disabledDate={isFuture}
                    format="YYYY-MM-DD"
                    placeholder="Select bill date"
                    value={values.bill_date}
                    onChange={(v) => {
                      setFieldValue('bill_date', v);
                      setFieldTouched('bill_date', true, false);
                    }}
                    style={{ width: '100%' }}
                  />
                </Form.Item>
                <Form.Item
                  label="Description"
                  validateStatus={fieldStatus('description')}
                  help={fieldHelp('description')}
                >
                  <Input.TextArea
                    aria-label="Description"
                    name="description"
                    rows={3}
                    maxLength={DESCRIPTION_MAX}
                    showCount
                    value={values.description}
                    onChange={(e) => setFieldValue('description', e.target.value)}
                    onBlur={() => setFieldTouched('description', true)}
                  />
                </Form.Item>
                <Form.Item
                  label="Payment receipt"
                  required
                  validateStatus={receiptError ? 'error' : fieldStatus('document_id')}
                  help={receiptError || fieldHelp('document_id') || 'PDF, PNG or JPG, up to 10 MB'}
                >
                  <Upload
                    accept={ACCEPTED_RECEIPT_TYPES}
                    maxCount={1}
                    fileList={fileList}
                    beforeUpload={(file) => {
                      if (!isAllowedReceipt(file)) {
                        setReceiptError('Upload a PDF, PNG, or JPG file');
                        return Upload.LIST_IGNORE;
                      }
                      if (file.size > MAX_RECEIPT_BYTES) {
                        setReceiptError('File size must be 10 MB or less');
                        return Upload.LIST_IGNORE;
                      }
                      setReceiptError(null);
                      return true;
                    }}
                    customRequest={async ({ file, onSuccess, onError }) => {
                      setUploading(true);
                      setReceiptError(null);
                      try {
                        const doc = await claimService.uploadReceipt(file);
                        setFieldValue('document_id', doc?.id ?? null);
                        setFieldTouched('document_id', true, false);
                        onSuccess?.(doc, file);
                      } catch (err) {
                        setReceiptError(readError(err, 'Could not upload the receipt').message);
                        onError?.(err);
                      } finally {
                        setUploading(false);
                      }
                    }}
                    onChange={({ fileList: nextList }) => {
                      setFileList(nextList);
                    }}
                    onRemove={() => {
                      setFieldValue('document_id', null);
                      setFieldTouched('document_id', true, false);
                      setFileList([]);
                      setReceiptError(null);
                    }}
                  >
                    <Button icon={<UploadOutlined />} disabled={uploading}>
                      {uploading ? 'Uploading...' : 'Upload receipt'}
                    </Button>
                  </Upload>
                </Form.Item>
                <Space>
                  <Button
                    type="primary"
                    htmlType="submit"
                    loading={isSubmitting}
                    disabled={isSubmitting || uploading || components.length === 0}
                  >
                    {claim ? 'Save changes' : 'Submit claim'}
                  </Button>
                  <Button onClick={onClose} disabled={isSubmitting}>
                    Cancel
                  </Button>
                </Space>
              </Form>
            );
          }}
        </Formik>
      )}
    </Drawer>
  );
}

ClaimForm.propTypes = {
  open: PropTypes.bool,
  onClose: PropTypes.func,
  onSubmitted: PropTypes.func,
  claim: PropTypes.object,
};
