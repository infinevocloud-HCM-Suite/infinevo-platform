import { useEffect, useMemo, useState } from 'react';
import PropTypes from 'prop-types';
import {
  Alert,
  Button,
  Col,
  Drawer,
  Form,
  Input,
  InputNumber,
  Row,
  Select,
  Space,
  Switch,
  Tag,
  Typography,
  Upload,
} from 'antd';
import { DownloadOutlined, EyeOutlined, UploadOutlined, DeleteOutlined } from '@ant-design/icons';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { letterService, showFile } from './letterService.js';
import { LetterEditor, fieldToken } from './LetterEditor.jsx';

const { Text } = Typography;

/** A first draft for a new editor template, so HR edits rather than starts from nothing. */
export const STARTERS = {
  SALARY_REVISION:
    '<p>{{issue_date}}</p>' +
    '<p>{{employee_name}}<br>{{employee_number}}, {{designation}}, {{department}}</p>' +
    '<p><b>Revision of your salary</b></p>' +
    '<p>Dear {{employee_first_name}},</p>' +
    '<p>We are pleased to tell you that your yearly cost to company (CTC) is revised from {{old_ctc}} to ' +
    '<b>{{new_ctc}}</b> from {{effective_date}}. The details are below.</p>' +
    '<p>{{salary_table}}</p>' +
    '<p>{{variable_pay_note}}</p>' +
    '<p>All other terms of your employment stay the same.</p>' +
    '<p>Yours sincerely,</p>' +
    '<p>{{signatory_name}}<br>{{signatory_title}}<br>{{company_name}}</p>',
};

const WORD_ACCEPT = '.docx';
const LETTERHEAD_ACCEPT = '.png,.jpg,.jpeg,.pdf';

/**
 * W-124.4: write or upload one letter template. An editor template has the editor, margins and a letterhead; a Word
 * template has its file. Both have a name, a signatory and the default switch.
 */
export function LetterTemplateDrawer({ open, template, format, types, onClose, onSaved }) {
  const [form] = Form.useForm();
  const editing = Boolean(template);
  const isWord = (template?.format || format) === 'WORD';
  const [letterType, setLetterType] = useState(template?.letterType || types[0]?.type);
  const [body, setBody] = useState('');
  const [wordFile, setWordFile] = useState(null);
  const [current, setCurrent] = useState(template);
  const [saving, setSaving] = useState(false);
  const [previewing, setPreviewing] = useState(false);

  useEffect(() => {
    if (!open) return;
    const type = template?.letterType || types[0]?.type;
    setLetterType(type);
    setCurrent(template);
    setWordFile(null);
    setBody(template?.bodyHtml ?? (isWord ? '' : STARTERS[type] || ''));
    form.setFieldsValue({
      name: template?.name || '',
      letterType: type,
      signatoryName: template?.signatoryName || '',
      signatoryTitle: template?.signatoryTitle || '',
      marginTopMm: template?.marginTopMm ?? 40,
      marginBottomMm: template?.marginBottomMm ?? 25,
      isDefault: template?.isDefault ?? false,
    });
  }, [open, template, types, isWord, form]);

  const fields = useMemo(() => types.find((t) => t.type === letterType)?.fields || [], [types, letterType]);

  const save = async () => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    if (isWord && !editing && !wordFile) {
      errorMsg('Choose a file', 'Upload the Word .docx template.');
      return;
    }
    setSaving(true);
    try {
      const common = {
        name: values.name,
        signatoryName: values.signatoryName ?? '',
        signatoryTitle: values.signatoryTitle ?? '',
        isDefault: values.isDefault,
      };
      let saved;
      if (!editing) {
        saved = isWord
          ? await letterService.createWord(wordFile, { ...common, letterType: values.letterType })
          : await letterService.createEditor({
              ...common,
              letterType: values.letterType,
              bodyHtml: body,
              marginTopMm: values.marginTopMm,
              marginBottomMm: values.marginBottomMm,
            });
      } else {
        saved = await letterService.update(template.id, {
          ...common,
          ...(isWord ? {} : { bodyHtml: body, marginTopMm: values.marginTopMm, marginBottomMm: values.marginBottomMm }),
        });
        if (isWord && wordFile) saved = await letterService.replaceWord(template.id, wordFile);
      }
      setCurrent(saved);
      setWordFile(null);
      if (saved.unknownFields?.length > 0) {
        errorMsg(
          'Saved, with unknown fields',
          `These fields are not in the list and must be fixed before a letter is issued: ${saved.unknownFields.join(', ')}`
        );
      } else {
        successMsg('Saved', `${saved.name} is saved.`);
      }
      onSaved?.(saved);
    } catch (err) {
      errorMsg(err);
    } finally {
      setSaving(false);
    }
  };

  const preview = async () => {
    setPreviewing(true);
    try {
      if (isWord) {
        showFile(await letterService.sample(current.id));
      } else {
        const v = form.getFieldsValue();
        showFile(
          await letterService.preview({
            letterType,
            bodyHtml: body,
            marginTopMm: v.marginTopMm,
            marginBottomMm: v.marginBottomMm,
            signatoryName: v.signatoryName,
            signatoryTitle: v.signatoryTitle,
            templateId: current?.id,
          })
        );
      }
    } catch (err) {
      errorMsg(err);
    } finally {
      setPreviewing(false);
    }
  };

  const uploadLetterhead = async (fileObj) => {
    try {
      const saved = await letterService.setLetterhead(current.id, fileObj);
      setCurrent(saved);
      successMsg('Letterhead added', `${saved.letterheadFileName} prints behind every page.`);
      onSaved?.(saved);
    } catch (err) {
      errorMsg(err);
    }
    return false;
  };

  const removeLetterhead = async () => {
    try {
      const saved = await letterService.removeLetterhead(current.id);
      setCurrent(saved);
      onSaved?.(saved);
    } catch (err) {
      errorMsg(err);
    }
  };

  const title = editing
    ? `Edit ${template.name}`
    : isWord
      ? 'Upload a Word template'
      : 'New letter template';

  return (
    <Drawer
      open={open}
      title={title}
      width={isWord ? 640 : 1000}
      onClose={onClose}
      destroyOnHidden
      extra={
        <Space>
          <Button
            icon={<EyeOutlined />}
            loading={previewing}
            disabled={isWord && !current}
            onClick={preview}
          >
            {isWord ? 'Sample' : 'Preview'}
          </Button>
          <Button type="primary" loading={saving} onClick={save}>
            Save
          </Button>
        </Space>
      }
    >
      <Form form={form} layout="vertical" requiredMark="optional">
        <Row gutter={16}>
          <Col span={isWord ? 24 : 12}>
            <Form.Item
              name="name"
              label="Template name"
              rules={[{ required: true, whitespace: true, message: 'Give the template a name' }]}
            >
              <Input maxLength={120} placeholder="Salary revision letter" />
            </Form.Item>
          </Col>
          <Col span={isWord ? 24 : 12}>
            <Form.Item name="letterType" label="Letter type" rules={[{ required: true }]}>
              <Select
                disabled={editing}
                options={types.map((t) => ({ value: t.type, label: t.label }))}
                onChange={(t) => {
                  setLetterType(t);
                  if (!editing && !isWord) setBody(STARTERS[t] || '');
                }}
              />
            </Form.Item>
          </Col>
          <Col span={12}>
            <Form.Item name="signatoryName" label="Signatory name">
              <Input maxLength={120} placeholder="Priya Nair" />
            </Form.Item>
          </Col>
          <Col span={12}>
            <Form.Item name="signatoryTitle" label="Signatory title">
              <Input maxLength={120} placeholder="Head of HR" />
            </Form.Item>
          </Col>
          {!isWord && (
            <>
              <Col span={6}>
                <Form.Item name="marginTopMm" label="Top margin (mm)" tooltip="Room for the letterhead at the top">
                  <InputNumber min={0} max={120} style={{ width: '100%' }} />
                </Form.Item>
              </Col>
              <Col span={6}>
                <Form.Item name="marginBottomMm" label="Bottom margin (mm)">
                  <InputNumber min={0} max={120} style={{ width: '100%' }} />
                </Form.Item>
              </Col>
            </>
          )}
          <Col span={isWord ? 24 : 12}>
            <Form.Item
              name="isDefault"
              label="Default for this letter type"
              valuePropName="checked"
              tooltip="Issue letter picks the default first"
            >
              <Switch />
            </Form.Item>
          </Col>
        </Row>
      </Form>

      {!isWord && (
        <>
          <Space style={{ marginBottom: 12 }} wrap>
            <Text strong>Letterhead</Text>
            {current?.letterheadFileName ? (
              <>
                <Tag>{current.letterheadFileName}</Tag>
                <Button size="small" icon={<DeleteOutlined />} onClick={removeLetterhead}>
                  Remove
                </Button>
              </>
            ) : (
              <Text type="secondary">None</Text>
            )}
            <Upload
              accept={LETTERHEAD_ACCEPT}
              showUploadList={false}
              beforeUpload={uploadLetterhead}
              disabled={!current}
            >
              <Button size="small" icon={<UploadOutlined />} disabled={!current}>
                {current?.letterheadFileName ? 'Replace' : 'Add letterhead'}
              </Button>
            </Upload>
            {!current && <Text type="secondary">Save the template first, then add a PNG, JPG or PDF letterhead.</Text>}
          </Space>
          <LetterEditor value={body} onChange={setBody} fields={fields} />
          <Text type="secondary" style={{ display: 'block', marginTop: 8, fontSize: 12 }}>
            A table field must be on a line of its own. Use Preview to see the letter with sample values.
          </Text>
        </>
      )}

      {isWord && (
        <Space direction="vertical" style={{ width: '100%' }}>
          <Alert
            type="info"
            showIcon
            message="Write the letter in Word and type each field where its value goes, for example {{employee_name}}."
            description="A table field such as {{salary_table}} must be alone on its own line. Save the file as .docx."
          />
          <Space wrap>
            <Upload
              accept={WORD_ACCEPT}
              maxCount={1}
              beforeUpload={(f) => {
                setWordFile(f);
                return false;
              }}
              onRemove={() => setWordFile(null)}
              fileList={wordFile ? [{ uid: '1', name: wordFile.name, status: 'done' }] : []}
            >
              <Button icon={<UploadOutlined />}>{editing ? 'Replace Word file' : 'Choose Word file'}</Button>
            </Upload>
            {current?.wordFileName && (
              <Button
                icon={<DownloadOutlined />}
                onClick={async () => {
                  try {
                    showFile(await letterService.wordFile(current.id));
                  } catch (err) {
                    errorMsg(err);
                  }
                }}
              >
                {current.wordFileName}
              </Button>
            )}
          </Space>
          {current?.unknownFields?.length > 0 && (
            <Alert
              type="warning"
              showIcon
              message={`Unknown fields: ${current.unknownFields.join(', ')}`}
              description="Fix them in Word and upload the file again before issuing a letter."
            />
          )}
          {current?.fieldsUsed?.length > 0 && (
            <Text type="secondary">Fields found: {current.fieldsUsed.join(', ')}</Text>
          )}
        </Space>
      )}

      <div style={{ marginTop: 20 }}>
        <Text strong>Fields you can use</Text>
        <div data-testid="field-list" style={{ marginTop: 8 }}>
          {fields.map((f) => (
            <Tag key={f.name} style={{ marginBottom: 6 }} title={f.label}>
              {fieldToken(f.name)} · {f.label}
            </Tag>
          ))}
        </div>
      </div>
    </Drawer>
  );
}

LetterTemplateDrawer.propTypes = {
  open: PropTypes.bool,
  template: PropTypes.object,
  format: PropTypes.oneOf(['EDITOR', 'WORD']),
  types: PropTypes.arrayOf(PropTypes.object).isRequired,
  onClose: PropTypes.func,
  onSaved: PropTypes.func,
};
