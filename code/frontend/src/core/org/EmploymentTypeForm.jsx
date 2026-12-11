import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { resolveBackTarget } from '@shared/ui/listView.js';
import { useEffect, useState } from 'react';
import { useNavigate, useParams, useLocation } from 'react-router-dom';
import { Formik, Form as FormikForm } from 'formik';
import * as Yup from 'yup';
import { Card, Row, Col, Input, Select, Switch, Button, Typography, Space, Spin, Modal, theme } from 'antd';
import { SaveOutlined } from '@ant-design/icons';
import { useCan, NotEntitled, NotFound } from '@shell/screens';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { employmentTypeService, NATURE_OPTIONS } from './employmentTypeService.js';

const { Text } = Typography;

const validationSchema = Yup.object().shape({
  code: Yup.string()
    .trim()
    .required('Type code is required')
    .max(32, 'At most 32 characters'),
  name: Yup.string()
    .trim()
    .required('Type name is required')
    .max(128, 'At most 128 characters'),
  nature: Yup.string().required('Nature is required'),
  active: Yup.boolean().default(true),
});

const natureHelp = (nature) => NATURE_OPTIONS.find((n) => n.value === nature)?.help || '';

/** New / Edit employment type (W-125.1). The code is fixed once created; name, nature and active change. */
export function EmploymentTypeForm() {
  const canManage = useCan('core.org.manage');
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const location = useLocation();
  const { id } = useParams();
  const backTo = resolveBackTarget(location.state?.from, ['/org/employment-types'], '/org/employment-types');

  const isEdit = Boolean(id);
  const [loading, setLoading] = useState(isEdit);
  const [notFound, setNotFound] = useState(false);
  const [original, setOriginal] = useState(null);
  // A nature change on a type employees hold waits here until HR confirms it (spec section 9).
  const [pending, setPending] = useState(null);
  const [saving, setSaving] = useState(false);
  const [initialValues, setInitialValues] = useState({
    code: '',
    name: '',
    nature: 'EMPLOYEE',
    active: true,
  });

  useEffect(() => {
    if (!canManage || !id) return;
    let active = true;
    setLoading(true);
    employmentTypeService
      .get(id)
      .then((data) => {
        if (!active) return;
        if (!data) {
          setNotFound(true);
          return;
        }
        setOriginal(data);
        setInitialValues({
          code: data.code || '',
          name: data.name || '',
          nature: data.nature || 'EMPLOYEE',
          active: data.active ?? true,
        });
      })
      .catch((err) => {
        if (active) {
          setNotFound(true);
          errorMsg(err);
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [canManage, id]);

  if (!canManage) {
    return <NotEntitled />;
  }

  if (notFound) {
    return <NotFound />;
  }

  const save = async (payload) => {
    setSaving(true);
    try {
      if (isEdit) {
        await employmentTypeService.update(id, payload);
        await successMsg('Type Updated', `${payload.name} has been updated.`);
      } else {
        await employmentTypeService.create(payload);
        await successMsg('Type Created', `${payload.name} has been created.`);
      }
      navigate(backTo);
    } catch (err) {
      await errorMsg(err);
    } finally {
      setSaving(false);
    }
  };

  const handleSubmit = async (values, { setSubmitting }) => {
    const payload = {
      code: isEdit ? original.code : values.code.trim().toUpperCase(),
      name: values.name.trim(),
      nature: values.nature,
      active: Boolean(values.active),
    };
    setSubmitting(false);
    const holders = Number(original?.employeeCount || 0);
    if (isEdit && holders > 0 && values.nature !== original.nature) {
      setPending({ payload, holders });
      return;
    }
    await save(payload);
  };

  const confirmNatureChange = async () => {
    const payload = pending?.payload;
    setPending(null);
    if (payload) await save(payload);
  };

  if (loading) {
    return (
      <Card variant="borderless" style={{ textAlign: 'center', padding: token.paddingLG }}>
        <Spin size="large" />
      </Card>
    );
  }

  const isDefault = Boolean(original?.defaultType);
  const pendingNature = NATURE_OPTIONS.find((n) => n.value === pending?.payload?.nature);

  return (
    <div className="saas-page-container fadeSlideUp" style={{ maxWidth: 880, margin: '0 auto' }}>
      <Card className="saas-card" variant="borderless">
        <PageHeader
          title={isEdit ? 'Edit Employment Type' : 'New Employment Type'}
          subtitle="The nature decides whether salary payroll pays the people who hold this type."
          onBack={() => navigate(backTo)}
          backLabel="Back to Employment Types"
        />

        <Formik
          initialValues={initialValues}
          validationSchema={validationSchema}
          enableReinitialize={true}
          onSubmit={handleSubmit}
        >
          {({ values, errors, touched, handleChange, setFieldValue }) => (
            <FormikForm noValidate>
              <Row gutter={[24, 16]}>
                <Col xs={24} sm={12}>
                  <label htmlFor="input-code" style={{ display: 'block', marginBottom: 4 }}>
                    <Text strong>Type Code *</Text>
                  </label>
                  <Input
                    id="input-code"
                    name="code"
                    placeholder="e.g. FIXED_TERM"
                    maxLength={32}
                    value={values.code}
                    onChange={handleChange}
                    readOnly={isEdit}
                    disabled={isEdit}
                    status={touched.code && errors.code ? 'error' : ''}
                  />
                  {isEdit ? (
                    <Text type="secondary" style={{ fontSize: 12 }}>
                      The code is fixed once created.
                    </Text>
                  ) : (
                    touched.code &&
                    errors.code && (
                      <Text type="danger" style={{ fontSize: 12 }}>
                        {errors.code}
                      </Text>
                    )
                  )}
                </Col>

                <Col xs={24} sm={12}>
                  <label htmlFor="input-name" style={{ display: 'block', marginBottom: 4 }}>
                    <Text strong>Type Name *</Text>
                  </label>
                  <Input
                    id="input-name"
                    name="name"
                    placeholder="e.g. Fixed-term"
                    maxLength={128}
                    value={values.name}
                    onChange={handleChange}
                    status={touched.name && errors.name ? 'error' : ''}
                  />
                  {touched.name && errors.name && (
                    <Text type="danger" style={{ fontSize: 12 }}>
                      {errors.name}
                    </Text>
                  )}
                </Col>

                <Col xs={24} sm={12}>
                  <label htmlFor="select-nature" style={{ display: 'block', marginBottom: 4 }}>
                    <Text strong>Nature *</Text>
                  </label>
                  <Select
                    id="select-nature"
                    style={{ width: '100%' }}
                    value={values.nature}
                    onChange={(val) => setFieldValue('nature', val)}
                    options={NATURE_OPTIONS.map((n) => ({ value: n.value, label: n.label }))}
                    status={touched.nature && errors.nature ? 'error' : ''}
                  />
                  <div>
                    <Text type="secondary" style={{ fontSize: 12 }} id="text-nature-help">
                      {natureHelp(values.nature)}
                    </Text>
                  </div>
                  {isEdit && Number(original?.employeeCount || 0) > 0 && (
                    <div>
                      <Text type="warning" style={{ fontSize: 12 }} id="text-holders">
                        {original.employeeCount} employee(s) hold this type. A nature change moves all of them.
                      </Text>
                    </div>
                  )}
                </Col>

                <Col xs={24} sm={12}>
                  <Space direction="vertical" size="small">
                    <label htmlFor="switch-active">
                      <Text strong>Active</Text>
                    </label>
                    <Space align="center">
                      <Switch
                        id="switch-active"
                        checked={values.active}
                        disabled={isDefault}
                        onChange={(checked) => setFieldValue('active', checked)}
                      />
                      <Text type="secondary">
                        {isDefault
                          ? 'The default type stays active.'
                          : 'Offered when adding or editing an employee'}
                      </Text>
                    </Space>
                  </Space>
                </Col>
              </Row>

              <div style={{ marginTop: token.marginLG, display: 'flex', justifyContent: 'flex-end', gap: 12 }}>
                <Button className="btn-spring" onClick={() => navigate(backTo)}>
                  Cancel
                </Button>
                <Button
                  type="primary"
                  className="btn-spring"
                  htmlType="submit"
                  icon={<SaveOutlined />}
                  loading={saving}
                  id="btn-submit-type"
                >
                  {isEdit ? 'Save Changes' : 'Create Type'}
                </Button>
              </div>
            </FormikForm>
          )}
        </Formik>

        <Modal
          title="Change the nature for everyone who holds this type?"
          open={Boolean(pending)}
          onCancel={() => setPending(null)}
          footer={[
            <Button key="cancel" className="btn-spring" onClick={() => setPending(null)} id="btn-nature-cancel">
              Cancel
            </Button>,
            <Button
              key="confirm"
              type="primary"
              className="btn-spring"
              onClick={confirmNatureChange}
              id="btn-nature-confirm"
            >
              Change nature
            </Button>,
          ]}
        >
          <Text id="text-nature-confirm">
            {pending
              ? `${pending.holders} employee${pending.holders === 1 ? '' : 's'} will move to ${
                  pendingNature?.label || pending.payload.nature
                } at once. ${pendingNature?.help || ''}`
              : ''}
          </Text>
        </Modal>
      </Card>
    </div>
  );
}
