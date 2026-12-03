import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { LetterEditor, appendField, fieldToken } from './LetterEditor.jsx';

const FIELDS = [
  { name: 'employee_name', label: 'Employee name', table: false },
  { name: 'salary_table', label: 'Salary table', table: true },
];

describe('LetterEditor (W-124.4)', () => {
  it('appendField puts a text field inside the last paragraph and a table on its own line', () => {
    expect(fieldToken('new_ctc')).toBe('{{new_ctc}}');
    expect(appendField('<p>Dear</p>', FIELDS[0])).toBe('<p>Dear {{employee_name}}</p>');
    expect(appendField('<p>Dear</p>', FIELDS[1])).toBe('<p>Dear</p><p>{{salary_table}}</p>');
    expect(appendField('', FIELDS[0])).toBe('<p>{{employee_name}}</p>');
  });

  it('shows the value and inserts a picked field, reporting the new HTML', () => {
    const onChange = vi.fn();
    render(<LetterEditor value="<p>Dear</p>" onChange={onChange} fields={FIELDS} />);
    const box = screen.getByRole('textbox', { name: 'Letter text' });
    expect(box.innerHTML).toBe('<p>Dear</p>');

    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Insert field' }));
    fireEvent.click(screen.getByText('Salary table (table)'));

    expect(onChange).toHaveBeenLastCalledWith('<p>Dear</p><p>{{salary_table}}</p>');
  });
});
