import { useEffect, useRef } from 'react';
import PropTypes from 'prop-types';
import { Button, Select, Space, Tooltip, theme } from 'antd';
import {
  BoldOutlined,
  ItalicOutlined,
  UnderlineOutlined,
  OrderedListOutlined,
  UnorderedListOutlined,
  AlignLeftOutlined,
  AlignCenterOutlined,
  AlignRightOutlined,
} from '@ant-design/icons';

/** The text a field is written as in a template. */
export function fieldToken(name) {
  return `{{${name}}}`;
}

/**
 * HTML with the field inserted at the end: inline for a text field, its own paragraph for a table. Used when the
 * browser cannot insert at the caret (no selection inside the editor).
 */
export function appendField(html, field) {
  const token = fieldToken(field.name);
  if (field.table) return `${html || ''}<p>${token}</p>`;
  const trimmed = (html || '').trim();
  if (trimmed.endsWith('</p>')) return `${trimmed.slice(0, -4)} ${token}</p>`;
  return `${trimmed}<p>${token}</p>`;
}

const TOOLS = [
  { cmd: 'bold', icon: <BoldOutlined />, label: 'Bold' },
  { cmd: 'italic', icon: <ItalicOutlined />, label: 'Italic' },
  { cmd: 'underline', icon: <UnderlineOutlined />, label: 'Underline' },
  { cmd: 'insertUnorderedList', icon: <UnorderedListOutlined />, label: 'Bulleted list' },
  { cmd: 'insertOrderedList', icon: <OrderedListOutlined />, label: 'Numbered list' },
  { cmd: 'justifyLeft', icon: <AlignLeftOutlined />, label: 'Align left' },
  { cmd: 'justifyCenter', icon: <AlignCenterOutlined />, label: 'Centre' },
  { cmd: 'justifyRight', icon: <AlignRightOutlined />, label: 'Align right' },
];

const BLOCKS = [
  { value: 'p', label: 'Paragraph' },
  { value: 'h2', label: 'Heading' },
  { value: 'h3', label: 'Subheading' },
];

/**
 * W-124.4: the letter editor. Plain formatting (bold, lists, alignment, headings) and fields inserted as
 * {@code {{name}}}; the server cleans what is saved. A table field goes on a line of its own.
 */
export function LetterEditor({ value, onChange, fields, disabled }) {
  const ref = useRef(null);
  const { token } = theme.useToken();

  useEffect(() => {
    if (ref.current && ref.current.innerHTML !== (value || '')) {
      ref.current.innerHTML = value || '';
    }
  }, [value]);

  const emit = () => onChange?.(ref.current?.innerHTML || '');

  const exec = (cmd, arg) => {
    ref.current?.focus();
    if (typeof document.execCommand === 'function') {
      document.execCommand(cmd, false, arg);
    }
    emit();
  };

  const insertField = (name) => {
    const field = fields.find((f) => f.name === name);
    if (!field || !ref.current) return;
    const selection = typeof window.getSelection === 'function' ? window.getSelection() : null;
    const inside = selection && selection.rangeCount > 0 && ref.current.contains(selection.anchorNode);
    let done = false;
    if (inside && typeof document.execCommand === 'function') {
      done = field.table
        ? document.execCommand('insertHTML', false, `<p>${fieldToken(field.name)}</p>`)
        : document.execCommand('insertText', false, fieldToken(field.name));
    }
    if (!done) {
      ref.current.innerHTML = appendField(ref.current.innerHTML, field);
    }
    emit();
  };

  return (
    <div data-testid="letter-editor">
      <Space wrap size={4} style={{ marginBottom: 8 }}>
        <Select
          size="small"
          aria-label="Text style"
          style={{ width: 120 }}
          defaultValue="p"
          options={BLOCKS}
          disabled={disabled}
          onChange={(tag) => exec('formatBlock', tag)}
        />
        {TOOLS.map((t) => (
          <Tooltip key={t.cmd} title={t.label}>
            <Button
              size="small"
              icon={t.icon}
              aria-label={t.label}
              disabled={disabled}
              onMouseDown={(e) => e.preventDefault()}
              onClick={() => exec(t.cmd)}
            />
          </Tooltip>
        ))}
        <Select
          size="small"
          aria-label="Insert field"
          placeholder="Insert field"
          style={{ width: 220 }}
          value={null}
          showSearch
          optionFilterProp="label"
          disabled={disabled}
          options={fields.map((f) => ({ value: f.name, label: f.table ? `${f.label} (table)` : f.label }))}
          onChange={insertField}
        />
      </Space>
      <div
        ref={ref}
        role="textbox"
        aria-label="Letter text"
        aria-multiline="true"
        contentEditable={!disabled}
        suppressContentEditableWarning
        onInput={emit}
        onBlur={emit}
        style={{
          minHeight: 360,
          maxHeight: 560,
          overflowY: 'auto',
          border: `1px solid ${token.colorBorder}`,
          borderRadius: token.borderRadius,
          padding: '16px 20px',
          background: token.colorBgContainer,
          lineHeight: 1.5,
        }}
      />
    </div>
  );
}

LetterEditor.propTypes = {
  value: PropTypes.string,
  onChange: PropTypes.func,
  fields: PropTypes.arrayOf(
    PropTypes.shape({ name: PropTypes.string, label: PropTypes.string, table: PropTypes.bool })
  ).isRequired,
  disabled: PropTypes.bool,
};
