import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Alert, Button, Col, Drawer, Input, Popconfirm, Row, Select, Space, Table, Tag, Typography } from 'antd';
import { DownloadOutlined, EyeOutlined, FileDoneOutlined, MailOutlined } from '@ant-design/icons';
import { Link } from 'react-router-dom';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { formatDate, formatDateTime } from '@shared/ui/format.js';
import { letterService, showFile } from '@core/letters/letterService.js';

const { Text } = Typography;
const TYPE = 'SALARY_REVISION';

/**
 * W-124.4: issue the salary revision letter for one saved version (HR view). Pick a template (the default first),
 * change the signatory for this letter if needed, preview, issue. The file is stored in the employee's documents;
 * Send emails the employee a download link.
 */
export function IssueLetterDrawer({ open, version, onClose }) {
  const [templates, setTemplates] = useState([]);
  const [templateId, setTemplateId] = useState(null);
  const [signatoryName, setSignatoryName] = useState('');
  const [signatoryTitle, setSignatoryTitle] = useState('');
  const [issued, setIssued] = useState([]);
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(null);

  const pick = (list, id) => {
    const t = list.find((x) => x.id === id);
    setTemplateId(t?.id || null);
    setSignatoryName(t?.signatoryName || '');
    setSignatoryTitle(t?.signatoryTitle || '');
  };

  const loadIssued = useCallback(async () => {
    if (!version) return;
    setIssued((await letterService.issued(TYPE, version.id)) || []);
  }, [version]);

  useEffect(() => {
    if (!open || !version) return;
    let live = true;
    (async () => {
      setLoading(true);
      try {
        const [list, letters] = await Promise.all([letterService.list(TYPE), letterService.issued(TYPE, version.id)]);
        if (!live) return;
        const usable = (list || []).filter((t) => !t.retired);
        setTemplates(usable);
        setIssued(letters || []);
        pick(usable, (usable.find((t) => t.isDefault) || usable[0])?.id);
      } catch (err) {
        errorMsg(err);
      } finally {
        if (live) setLoading(false);
      }
    })();
    return () => {
      live = false;
    };
  }, [open, version]);

  const request = () => ({ templateId, letterType: TYPE, subjectId: version.id, signatoryName, signatoryTitle });

  const run = async (key, fn) => {
    setBusy(key);
    try {
      await fn();
    } catch (err) {
      errorMsg(err);
    } finally {
      setBusy(null);
    }
  };

  const preview = () => run('preview', async () => showFile(await letterService.previewLetter(request())));

  const issue = () =>
    run('issue', async () => {
      const letter = await letterService.issue(request());
      successMsg('Letter issued', `${letter.fileName} is saved in the employee's documents.`);
      await loadIssued();
    });

  const download = (letter) =>
    run(`download-${letter.id}`, async () => {
      const link = await letterService.link(letter.id);
      window.open(link.url, '_blank', 'noopener');
    });

  const send = (letter) =>
    run(`send-${letter.id}`, async () => {
      await letterService.send(letter.id);
      successMsg('Email sent', 'The employee gets a link to download the letter. It works for seven days.');
      await loadIssued();
    });

  const selected = templates.find((t) => t.id === templateId);

  const columns = [
    { title: 'Issued', dataIndex: 'issuedAt', key: 'issuedAt', render: (v) => formatDateTime(v) },
    { title: 'File', dataIndex: 'fileName', key: 'fileName' },
    {
      title: 'Signed by',
      key: 'signatory',
      render: (_, l) => [l.signatoryName, l.signatoryTitle].filter(Boolean).join(', ') || '—',
    },
    {
      title: 'Email',
      dataIndex: 'emailedAt',
      key: 'emailedAt',
      render: (v) => (v ? <Tag color="green">Sent {formatDate(v)}</Tag> : <Tag>Not sent</Tag>),
    },
    {
      title: 'Actions',
      key: 'actions',
      render: (_, l) => (
        <Space size={0}>
          <Button
            type="link"
            size="small"
            icon={<DownloadOutlined />}
            loading={busy === `download-${l.id}`}
            onClick={() => download(l)}
          >
            Download
          </Button>
          <Popconfirm
            title={l.emailedAt ? 'Send the email again?' : 'Email this letter to the employee?'}
            description="The email carries a download link, not the file."
            onConfirm={() => send(l)}
          >
            <Button type="link" size="small" icon={<MailOutlined />} loading={busy === `send-${l.id}`}>
              {l.emailedAt ? 'Send again' : 'Send'}
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  return (
    <Drawer
      open={open}
      onClose={onClose}
      width={760}
      destroyOnHidden
      title={version ? `Salary revision letter · from ${formatDate(version.effectiveFrom)}` : 'Salary revision letter'}
    >
      {!loading && templates.length === 0 ? (
        <Alert
          type="info"
          showIcon
          message="There is no salary revision letter template yet"
          description={
            <span>
              Add one in <Link to="/settings/letter-templates">Settings → Letter templates</Link>.
            </span>
          }
        />
      ) : (
        <Space direction="vertical" style={{ width: '100%' }} size="middle">
          <Row gutter={12}>
            <Col span={24}>
              <Text strong>Template</Text>
              <Select
                aria-label="Template"
                style={{ width: '100%', marginTop: 4 }}
                loading={loading}
                value={templateId}
                onChange={(id) => pick(templates, id)}
                options={templates.map((t) => ({
                  value: t.id,
                  label: `${t.name}${t.isDefault ? ' (default)' : ''} · ${t.format === 'WORD' ? 'Word' : 'PDF'}`,
                }))}
              />
            </Col>
          </Row>
          <Row gutter={12}>
            <Col span={12}>
              <Text strong>Signatory name</Text>
              <Input
                aria-label="Signatory name"
                style={{ marginTop: 4 }}
                maxLength={120}
                value={signatoryName}
                onChange={(e) => setSignatoryName(e.target.value)}
              />
            </Col>
            <Col span={12}>
              <Text strong>Signatory title</Text>
              <Input
                aria-label="Signatory title"
                style={{ marginTop: 4 }}
                maxLength={120}
                value={signatoryTitle}
                onChange={(e) => setSignatoryTitle(e.target.value)}
              />
            </Col>
          </Row>
          {selected?.unknownFields?.length > 0 && (
            <Alert
              type="warning"
              showIcon
              message={`This template has unknown fields: ${selected.unknownFields.join(', ')}. Fix it in Settings first.`}
            />
          )}
          <Space>
            <Button icon={<EyeOutlined />} disabled={!templateId} loading={busy === 'preview'} onClick={preview}>
              Preview
            </Button>
            <Button
              type="primary"
              icon={<FileDoneOutlined />}
              disabled={!templateId}
              loading={busy === 'issue'}
              onClick={issue}
            >
              Issue letter
            </Button>
          </Space>
          <Text type="secondary" style={{ fontSize: 12 }}>
            Issuing saves the letter in the employee&apos;s documents, where the employee can see it.
          </Text>
        </Space>
      )}

      <div style={{ marginTop: 24 }}>
        <Text strong>Letters issued for this version</Text>
        <Table
          style={{ marginTop: 8 }}
          size="small"
          rowKey="id"
          columns={columns}
          dataSource={issued}
          pagination={false}
          locale={{ emptyText: 'None yet' }}
          scroll={{ x: 'max-content' }}
        />
      </div>
    </Drawer>
  );
}

IssueLetterDrawer.propTypes = {
  open: PropTypes.bool,
  version: PropTypes.shape({ id: PropTypes.string, effectiveFrom: PropTypes.string }),
  onClose: PropTypes.func,
};
