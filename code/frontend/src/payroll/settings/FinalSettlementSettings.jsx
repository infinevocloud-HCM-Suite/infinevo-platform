import { useCallback, useEffect, useState } from 'react';
import { Alert, Button, Card, Form, Select, Space, Spin, message, theme } from 'antd';
import { SaveOutlined, SolutionOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { readError } from '../tax/apiError.js';
import { settlementService } from '../settlement/settlementService.js';
import {
  GRATUITY_WAGE_OPTIONS,
  LEAVE_DAY_RATE_OPTIONS,
  NOTICE_DAY_RATE_OPTIONS,
} from '../settlement/settlementLabels.js';

const DEFAULTS = {
  leaveDayRate: 'BASIC_DA_30',
  noticeDayRate: 'GROSS_30',
  wageBase: 'BASIC_DA_MIN_HALF_GROSS',
};

/**
 * Company settings for a final settlement (W-90 §2 decisions 3 and 4, W-91): the day rate for
 * leave encashment, the day rate for notice, and the pay gratuity is worked out on.
 *
 * The two day rates are one record (`/payroll/settlement-setting`) and the gratuity wage another
 * (`/payroll/gratuity/setting`), so Save sends only the record that changed and says which one
 * failed when one does. Without `payroll.settings.manage` the page is read-only.
 */
export function FinalSettlementSettings() {
  const { token } = theme.useToken();
  const canManage = useCan('payroll.settings.manage');

  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(DEFAULTS);
  const [values, setValues] = useState(DEFAULTS);
  const [saveError, setSaveError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const [setting, gratuity] = await Promise.all([
        settlementService.getSetting(),
        settlementService.getGratuitySetting(),
      ]);
      const next = {
        leaveDayRate: setting?.leaveDayRate || DEFAULTS.leaveDayRate,
        noticeDayRate: setting?.noticeDayRate || DEFAULTS.noticeDayRate,
        wageBase: gratuity?.wageBase || DEFAULTS.wageBase,
      };
      setSaved(next);
      setValues(next);
    } catch (err) {
      setLoadError(readError(err, 'Could not load the final settlement settings'));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  const ratesChanged = values.leaveDayRate !== saved.leaveDayRate || values.noticeDayRate !== saved.noticeDayRate;
  const wageChanged = values.wageBase !== saved.wageBase;
  const dirty = ratesChanged || wageChanged;

  const set = (name) => (value) => {
    setSaveError(null);
    setValues((current) => ({ ...current, [name]: value }));
  };

  const handleSave = async () => {
    setSaving(true);
    setSaveError(null);
    const next = { ...saved };
    const done = [];
    const failed = [];

    if (ratesChanged) {
      try {
        const res = await settlementService.saveSetting({
          leaveDayRate: values.leaveDayRate,
          noticeDayRate: values.noticeDayRate,
        });
        next.leaveDayRate = res?.leaveDayRate || values.leaveDayRate;
        next.noticeDayRate = res?.noticeDayRate || values.noticeDayRate;
        done.push('The day rates were saved.');
      } catch (err) {
        failed.push(`The day rates were not saved: ${readError(err, 'the server refused them').message}`);
      }
    }
    if (wageChanged) {
      try {
        const res = await settlementService.saveGratuitySetting({ wageBase: values.wageBase });
        next.wageBase = res?.wageBase || values.wageBase;
        done.push('The gratuity wage was saved.');
      } catch (err) {
        failed.push(`The gratuity wage was not saved: ${readError(err, 'the server refused it').message}`);
      }
    }

    setSaved(next);
    setSaving(false);
    if (failed.length === 0) {
      message.success('Final settlement settings saved');
    } else {
      setSaveError([...failed, ...done].join(' '));
    }
  };

  if (loading) {
    return (
      <div style={{ textAlign: 'center', padding: `${token.paddingXL * 2}px 0` }}>
        <Spin size="large" />
      </div>
    );
  }

  if (loadError) {
    return <LoadError title="Could not load the final settlement settings" error={loadError} onRetry={load} />;
  }

  return (
    <Card
      variant="borderless"
      title={
        <Space>
          <SolutionOutlined style={{ color: token.colorPrimary }} />
          <span>Final settlement</span>
        </Space>
      }
    >
      {saveError && (
        <Alert
          type="error"
          showIcon
          message={saveError}
          style={{ marginBottom: token.margin }}
          data-testid="fnf-settings-save-error"
        />
      )}
      <Form layout="vertical" style={{ maxWidth: 520 }}>
        <Form.Item
          label="Leave encashment day rate"
          htmlFor="select-leave-day-rate"
          extra="One day of unused leave is paid at this rate."
        >
          <Select
            id="select-leave-day-rate"
            options={LEAVE_DAY_RATE_OPTIONS}
            value={values.leaveDayRate}
            onChange={set('leaveDayRate')}
            disabled={!canManage || saving}
          />
        </Form.Item>
        <Form.Item
          label="Notice day rate"
          htmlFor="select-notice-day-rate"
          extra="One day of notice not served is paid or recovered at this rate."
        >
          <Select
            id="select-notice-day-rate"
            options={NOTICE_DAY_RATE_OPTIONS}
            value={values.noticeDayRate}
            onChange={set('noticeDayRate')}
            disabled={!canManage || saving}
          />
        </Form.Item>
        <Form.Item
          label="Gratuity wage"
          htmlFor="select-gratuity-wage"
          extra="The monthly pay that gratuity is worked out on."
        >
          <Select
            id="select-gratuity-wage"
            options={GRATUITY_WAGE_OPTIONS}
            value={values.wageBase}
            onChange={set('wageBase')}
            disabled={!canManage || saving}
          />
        </Form.Item>
      </Form>

      {canManage && (
        <Button
          id="btn-save-fnf-settings"
          type="primary"
          className="btn-spring"
          icon={<SaveOutlined />}
          loading={saving}
          disabled={!dirty}
          onClick={handleSave}
        >
          Save
        </Button>
      )}
    </Card>
  );
}

export default FinalSettlementSettings;
