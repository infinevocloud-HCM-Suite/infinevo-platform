import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { useNavigate, useParams } from 'react-router-dom';
import { Alert, Button, Card, Skeleton, Space, Typography, theme } from 'antd';
import { PrinterOutlined } from '@ant-design/icons';
import { NotEntitled, useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { formatDate } from '@shared/ui/format.js';
import { exitService } from './exitService.js';
import { LETTER_TITLES } from './exitLabels.js';

const { Paragraph, Text, Title } = Typography;

/** Only the letter prints: the menu, the header and the buttons are left off the page. */
export const LETTER_PRINT_CSS = `
  @media print {
    body * { visibility: hidden; }
    .exit-letter, .exit-letter * { visibility: visible; }
    .exit-letter { position: absolute; left: 0; top: 0; width: 100%; }
    .exit-letter .ant-card { box-shadow: none !important; border: none !important; }
    .no-print { display: none !important; }
  }
`;

/**
 * One letter as the server worded it (W-103 §8): the company heading, the date, the addressee or the recipient, the
 * paragraphs and the signatory. Printed by the browser; "Save as PDF" is the download.
 */
export function ExitLetterView({ letter }) {
  const { token } = theme.useToken();
  return (
    <div className="exit-letter" data-testid="exit-letter">
      <style>{LETTER_PRINT_CSS}</style>
      <Card variant="borderless" style={{ maxWidth: 760, margin: '0 auto' }}>
        <div style={{ textAlign: 'center', marginBottom: token.marginLG }}>
          {letter.companyName && (
            <Title level={4} style={{ marginBottom: token.marginXXS }}>
              {letter.companyName}
            </Title>
          )}
          {(letter.companyAddress || []).map((line) => (
            <div key={line}>
              <Text type="secondary">{line}</Text>
            </div>
          ))}
        </div>
        {letter.title && (
          <Title level={5} style={{ textAlign: 'center', letterSpacing: 1 }}>
            {letter.title}
          </Title>
        )}
        <Paragraph>Date: {formatDate(letter.issuedOn)}</Paragraph>
        {letter.addressee && (
          <Paragraph strong style={{ marginTop: token.margin }}>
            {letter.addressee}
          </Paragraph>
        )}
        {(letter.recipient || []).length > 0 && (
          <Paragraph>
            {letter.recipient.map((line) => (
              <span key={line} style={{ display: 'block' }}>
                {line}
              </span>
            ))}
          </Paragraph>
        )}
        {letter.subject && <Paragraph strong>Subject: {letter.subject}</Paragraph>}
        {letter.salutation && <Paragraph>{letter.salutation}</Paragraph>}
        {(letter.paragraphs || []).map((text) => (
          <Paragraph key={text} style={{ textAlign: 'justify' }}>
            {text}
          </Paragraph>
        ))}
        <Paragraph style={{ marginTop: token.marginLG }}>{letter.closing}</Paragraph>
        <div style={{ marginTop: token.marginXL }}>
          {letter.signatoryName && <div>{letter.signatoryName}</div>}
          <div>{letter.signatoryTitle}</div>
        </div>
      </Card>
    </div>
  );
}

ExitLetterView.propTypes = {
  letter: PropTypes.shape({
    companyName: PropTypes.string,
    companyAddress: PropTypes.arrayOf(PropTypes.string),
    title: PropTypes.string,
    issuedOn: PropTypes.string,
    addressee: PropTypes.string,
    recipient: PropTypes.arrayOf(PropTypes.string),
    subject: PropTypes.string,
    salutation: PropTypes.string,
    paragraphs: PropTypes.arrayOf(PropTypes.string),
    closing: PropTypes.string,
    signatoryName: PropTypes.string,
    signatoryTitle: PropTypes.string,
  }).isRequired,
};

/**
 * Loads one letter with `load` and shows it with "Print or save as PDF". A letter not ready yet is the server's 409,
 * shown as its reason; any other failure offers Retry.
 */
export function ExitLetterLoader({ load }) {
  const { token } = theme.useToken();
  const [letter, setLetter] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const read = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setLetter(await load());
    } catch (err) {
      setLetter(null);
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, [load]);

  useEffect(() => {
    read();
  }, [read]);

  if (loading) return <Skeleton active paragraph={{ rows: 8 }} />;
  if (error?.status === 409) {
    return <Alert type="info" showIcon message={error.message || 'This letter is not ready yet.'} data-testid="letter-not-ready" />;
  }
  if (error) return <LoadError title="Could not load the letter" error={error} onRetry={read} />;
  return (
    <div>
      <Space className="no-print" style={{ marginBottom: token.margin }}>
        <Button icon={<PrinterOutlined />} onClick={() => window.print()}>
          Print or save as PDF
        </Button>
      </Space>
      <ExitLetterView letter={letter} />
    </div>
  );
}

ExitLetterLoader.propTypes = {
  load: PropTypes.func.isRequired,
};

/** HR's letter page, `/hrms/exits/:id/letters/:kind` (W-103.5). */
export function ExitLetterPage() {
  const { id, kind } = useParams();
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const canManage = useCan('hrms.exit.manage');
  const load = useCallback(() => exitService.letter(id, kind), [id, kind]);

  if (!canManage) return <NotEntitled />;

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG }}>
      <div className="no-print">
        <PageHeader
          title={LETTER_TITLES[String(kind || '').toUpperCase()] || 'Letter'}
          onBack={() => navigate(`/hrms/exits/${encodeURIComponent(id)}`)}
          backLabel="Exit"
        />
      </div>
      <ExitLetterLoader load={load} />
    </div>
  );
}

export default ExitLetterPage;
