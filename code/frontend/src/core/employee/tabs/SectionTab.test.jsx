import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { SectionTab } from './SectionTab.jsx';
import { employeeService } from '../employeeService.js';
import { employmentTypeService } from '../../org/employmentTypeService.js';
import * as useCanModule from '@shell/screens';

vi.mock('../employeeService.js', () => ({
  employeeService: {
    section: vi.fn(),
    saveSection: vi.fn(),
  },
}));

vi.mock('../../org/employmentTypeService.js', async () => {
  const actual = await vi.importActual('../../org/employmentTypeService.js');
  return {
    ...actual,
    employmentTypeService: {
      list: vi.fn(),
    },
  };
});

/** The company's types, as GET /v1/employment-types returns them (W-125.1); Probation is retired. */
const EMPLOYMENT_TYPES = [
  { id: 'et-permanent', code: 'PERMANENT', name: 'Permanent', nature: 'EMPLOYEE', defaultType: true, active: true },
  { id: 'et-contract', code: 'CONTRACT', name: 'Contract', nature: 'EMPLOYEE', defaultType: false, active: true },
  { id: 'et-probation', code: 'PROBATION', name: 'Probation', nature: 'EMPLOYEE', defaultType: false, active: false },
];

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn().mockResolvedValue(true),
  errorMsg: vi.fn().mockResolvedValue(true),
}));

describe('SectionTab component', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    employmentTypeService.list.mockResolvedValue(EMPLOYMENT_TYPES);
  });

  it('bank: Narration Text shows only for Other, and Other without it is not saved', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    employeeService.section.mockResolvedValueOnce({
      paymentMode: 'BANK_TRANSFER',
      transferType: 'NEFT',
      creditNarration: 'SALARY',
    });

    const { unmount } = render(<SectionTab employeeId="emp-1" sectionName="bank" />);
    await waitFor(() => expect(screen.getByTitle('NEFT')).toBeDefined());
    expect(screen.getByText('Transfer Type')).toBeDefined();
    expect(screen.getByText('Credit Narration')).toBeDefined();
    expect(screen.queryByText('Narration Text')).toBeNull();
    unmount();

    employeeService.section.mockResolvedValueOnce({
      paymentMode: 'BANK_TRANSFER',
      transferType: 'IMPS',
      creditNarration: 'OTHER',
    });
    render(<SectionTab employeeId="emp-1" sectionName="bank" />);
    await waitFor(() => expect(screen.getByText('Narration Text')).toBeDefined());

    fireEvent.click(screen.getByRole('button', { name: /save bank details/i }));
    const { errorMsg } = await import('@shared/ui/msgHelper.js');
    await waitFor(() =>
      expect(errorMsg).toHaveBeenCalledWith({ message: 'Narration Text is required.' })
    );
    expect(employeeService.saveSection).not.toHaveBeenCalled();
  });

  it('loads section on mount and saves updated fields', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    employeeService.section.mockResolvedValueOnce({
      nationality: 'Indian',
      fatherName: 'Ramesh Rao',
    });
    employeeService.saveSection.mockResolvedValueOnce({});

    render(<SectionTab employeeId="emp-1" sectionName="personal" />);

    await waitFor(() => {
      expect(employeeService.section).toHaveBeenCalledWith('emp-1', 'personal');
      expect(screen.getByTitle('Indian')).toBeDefined();
      expect(screen.getByDisplayValue('Ramesh Rao')).toBeDefined();
    });

    const fatherNameInput = screen.getByDisplayValue('Ramesh Rao');
    fireEvent.change(fatherNameInput, { target: { value: 'Suresh Rao' } });

    const saveBtn = screen.getByRole('button', { name: /save personal details/i });
    fireEvent.click(saveBtn);

    await waitFor(() => {
      expect(employeeService.saveSection).toHaveBeenCalledWith(
        'emp-1',
        'personal',
        expect.objectContaining({ fatherName: 'Suresh Rao' })
      );
    });
  });

  it.each([
    ['contact', 'personalEmail', 'user@home.com', 'Save Contact Details', {}],
    ['identification', 'panNumber', 'ABCDE1234F', 'Save Identification Details', { aadhaarNumber: '123456789012' }],
    ['employment', 'payGrade', 'L5', 'Save Employment Details', {}],
    ['bank', 'bankName', 'State Bank', 'Save Bank Details', {}],
  ])('loads and saves %s section', async (sectionName, fieldName, fieldValue, buttonName, extraFields) => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    employeeService.section.mockResolvedValueOnce({
      [fieldName]: fieldValue,
      ...extraFields,
    });
    employeeService.saveSection.mockResolvedValueOnce({});

    render(<SectionTab employeeId="emp-1" sectionName={sectionName} />);

    await waitFor(() => {
      expect(employeeService.section).toHaveBeenCalledWith('emp-1', sectionName);
      expect(screen.getByDisplayValue(fieldValue)).toBeDefined();
    });

    const saveBtn = screen.getByRole('button', {
      name: (content) => content.toLowerCase().includes(buttonName.toLowerCase()),
    });
    fireEvent.click(saveBtn);

    await waitFor(() => {
      expect(employeeService.saveSection).toHaveBeenCalledWith(
        'emp-1',
        sectionName,
        expect.objectContaining({ [fieldName]: fieldValue })
      );
    });
  });

  it('validates that Aadhaar is required for identification section', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    employeeService.section.mockResolvedValueOnce({
      panNumber: 'ABCDE1234F',
    });

    render(<SectionTab employeeId="emp-1" sectionName="identification" />);

    await waitFor(() => {
      expect(screen.getByDisplayValue('ABCDE1234F')).toBeDefined();
    });

    const saveBtn = screen.getByRole('button', { name: /save identification details/i });
    fireEvent.click(saveBtn);

    expect(employeeService.saveSection).not.toHaveBeenCalled();
  });

  it('renders inputs as disabled and hides save button when permission is missing', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
    employeeService.section.mockResolvedValueOnce({
      fatherName: 'Ramesh Rao',
    });

    render(<SectionTab employeeId="emp-1" sectionName="personal" />);

    await waitFor(() => {
      const input = screen.getByDisplayValue('Ramesh Rao');
      expect(input.disabled || input.hasAttribute('disabled')).toBe(true);
    });

    expect(screen.queryByRole('button', { name: /save/i })).toBeNull();
  });

  it('renders read-only masked fields with reveal toggle when permission is missing', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
    employeeService.section.mockResolvedValueOnce({
      panNumber: 'ABCDE1234F',
    });

    render(<SectionTab employeeId="emp-1" sectionName="identification" />);

    await waitFor(() => {
      expect(screen.getByText('••••••••••••')).toBeDefined();
    });

    // Toggle reveal
    const revealBtn = screen.getByRole('button', { name: /reveal pan number/i });
    fireEvent.click(revealBtn);

    expect(screen.getByText('ABCDE1234F')).toBeDefined();
    expect(screen.queryByText('••••••••••••')).toBeNull();

    // Toggle hide
    const hideBtn = screen.getByRole('button', { name: /hide pan number/i });
    fireEvent.click(hideBtn);

    expect(screen.getByText('••••••••••••')).toBeDefined();
  });
  describe('Employment section (D-40, D-41)', () => {
    it('renders time zone as a searchable select that stays blank until picked', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({ payGrade: 'L5' });
      employeeService.saveSection.mockResolvedValueOnce({});

      render(<SectionTab employeeId="emp-1" sectionName="employment" />);

      await waitFor(() => expect(screen.getByDisplayValue('L5')).toBeDefined());

      const zoneInput = document.getElementById('field-timeZone');
      expect(zoneInput.getAttribute('role')).toBe('combobox');
      // A Select, not a text box: the typed text is a search, not the value.
      expect(zoneInput.closest('.ant-select-show-search')).toBeTruthy();

      fireEvent.click(screen.getByRole('button', { name: /save employment details/i }));
      await waitFor(() => expect(employeeService.saveSection).toHaveBeenCalled());
      const saved = employeeService.saveSection.mock.calls[0][2];
      // No zone was picked, so none is recorded: the browser's zone is not a fact about the employee.
      expect(saved.timeZone ?? null).toBeNull();
    });

    it('shows a stored zone and lets the user search and pick another', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({ timeZone: 'Asia/Kolkata' });
      employeeService.saveSection.mockResolvedValueOnce({});

      render(<SectionTab employeeId="emp-1" sectionName="employment" />);

      await waitFor(() => expect(screen.getByTitle('Asia/Kolkata')).toBeDefined());

      const zoneInput = document.getElementById('field-timeZone');
      fireEvent.mouseDown(zoneInput);
      fireEvent.change(zoneInput, { target: { value: 'Europe/Lon' } });
      const option = await waitFor(() => {
        const found = Array.from(document.querySelectorAll('.ant-select-item-option')).find(
          (el) => el.getAttribute('title') === 'Europe/London'
        );
        if (!found) throw new Error('Europe/London not offered');
        return found;
      });
      fireEvent.click(option);

      fireEvent.click(screen.getByRole('button', { name: /save employment details/i }));
      await waitFor(() =>
        expect(employeeService.saveSection).toHaveBeenCalledWith(
          'emp-1',
          'employment',
          expect.objectContaining({ timeZone: 'Europe/London' })
        )
      );
    });

    it('does not invent a zone for a read-only viewer', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
      employeeService.section.mockResolvedValueOnce({ payGrade: 'L5' });

      render(<SectionTab employeeId="emp-1" sectionName="employment" />);

      await waitFor(() => expect(screen.getByDisplayValue('L5')).toBeDefined());
      const select = document.getElementById('field-timeZone').closest('.ant-select');
      expect(select.querySelector('.ant-select-selection-item')).toBeNull();
    });

    it('renders shift start and end as HH:mm time pickers and saves HH:mm', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({
        timeZone: 'Asia/Kolkata',
        shiftStartTime: '09:00:00',
        shiftEndTime: '18:00',
      });
      employeeService.saveSection.mockResolvedValueOnce({});

      render(<SectionTab employeeId="emp-1" sectionName="employment" />);

      await waitFor(() => {
        expect(screen.getByDisplayValue('09:00')).toBeDefined();
        expect(screen.getByDisplayValue('18:00')).toBeDefined();
      });
      const start = document.getElementById('field-shiftStartTime');
      expect(start.closest('.ant-picker')).toBeTruthy();
      expect(start.getAttribute('placeholder')).toBe('HH:mm');

      fireEvent.mouseDown(start);
      fireEvent.change(start, { target: { value: '10:30' } });
      fireEvent.keyDown(start, { key: 'Enter', code: 'Enter' });

      fireEvent.click(screen.getByRole('button', { name: /save employment details/i }));
      await waitFor(() =>
        expect(employeeService.saveSection).toHaveBeenCalledWith(
          'emp-1',
          'employment',
          expect.objectContaining({ shiftStartTime: '10:30', shiftEndTime: '18:00' })
        )
      );
    });

    it('carries employment type, probation end and notice period', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({
        timeZone: 'Asia/Kolkata',
        employmentTypeId: 'et-contract',
        employmentTypeCode: 'CONTRACT',
        employmentTypeName: 'Contract',
        probationEndDate: '2026-10-01',
        noticePeriodDays: 30,
      });
      employeeService.saveSection.mockResolvedValueOnce({});

      render(<SectionTab employeeId="emp-1" sectionName="employment" />);

      await waitFor(() => {
        expect(screen.getByTitle('Contract')).toBeDefined();
        expect(screen.getByDisplayValue('2026-10-01')).toBeDefined();
        expect(screen.getByDisplayValue('30')).toBeDefined();
      });

      const notice = document.getElementById('field-noticePeriodDays');
      fireEvent.change(notice, { target: { value: '60' } });
      fireEvent.blur(notice);

      fireEvent.click(screen.getByRole('button', { name: /save employment details/i }));
      await waitFor(() =>
        expect(employeeService.saveSection).toHaveBeenCalledWith(
          'emp-1',
          'employment',
          expect.objectContaining({
            employmentTypeId: 'et-contract',
            probationEndDate: '2026-10-01',
            noticePeriodDays: 60,
          })
        )
      );
    });

    it('W-125.1: offers the active types and moves the employee to another by id', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({
        employmentTypeId: 'et-permanent',
        employmentTypeName: 'Permanent',
      });
      employeeService.saveSection.mockResolvedValueOnce({});

      render(<SectionTab employeeId="emp-1" sectionName="employment" />);
      await waitFor(() => expect(screen.getByTitle('Permanent')).toBeDefined());

      fireEvent.mouseDown(document.getElementById('field-employmentTypeId'));
      const option = await waitFor(() => {
        const titles = Array.from(document.querySelectorAll('.ant-select-item-option')).map((el) =>
          el.getAttribute('title')
        );
        expect(titles).toEqual(['Permanent', 'Contract']);
        return Array.from(document.querySelectorAll('.ant-select-item-option')).find(
          (el) => el.getAttribute('title') === 'Contract'
        );
      });
      fireEvent.click(option);

      fireEvent.click(screen.getByRole('button', { name: /save employment details/i }));
      await waitFor(() =>
        expect(employeeService.saveSection).toHaveBeenCalledWith(
          'emp-1',
          'employment',
          expect.objectContaining({ employmentTypeId: 'et-contract' })
        )
      );
    });

    it('W-125.1: keeps an inactive type the employee holds visible', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({
        employmentTypeId: 'et-probation',
        employmentTypeName: 'Probation',
      });

      render(<SectionTab employeeId="emp-1" sectionName="employment" />);
      await waitFor(() => expect(screen.getByTitle('Probation (inactive)')).toBeDefined());
    });

    it('W-125.1: shows the held type by name when the list cannot be read', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
      employmentTypeService.list.mockRejectedValueOnce({ status: 403 });
      employeeService.section.mockResolvedValueOnce({
        employmentTypeId: 'et-contract',
        employmentTypeName: 'Contract',
      });

      render(<SectionTab employeeId="emp-1" sectionName="employment" />);
      await waitFor(() => expect(screen.getByTitle('Contract')).toBeDefined());
    });
  });

  describe('Identification section document dropdowns (D-109)', () => {
    it('renders immigrationStatus, idProofType, and addressProofType as select dropdowns with standard options', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({
        panNumber: 'ABCDE1234F',
        aadhaarNumber: '123456789012',
        immigrationStatus: 'Citizen',
        idProofType: 'Passport',
        addressProofType: 'Driving Licence',
      });

      render(<SectionTab employeeId="emp-1" sectionName="identification" />);

      await waitFor(() => {
        expect(document.getElementById('field-immigrationStatus')).not.toBeNull();
        expect(document.getElementById('field-idProofType')).not.toBeNull();
        expect(document.getElementById('field-addressProofType')).not.toBeNull();
        expect(screen.getByTitle('Citizen')).toBeDefined();
        expect(screen.getByTitle('Passport')).toBeDefined();
        expect(screen.getByTitle('Driving Licence')).toBeDefined();
      });
    });
  });

  describe('Personal and Contact section dropdowns (D-111)', () => {
    it('renders nationality as a select dropdown with standard options in personal section', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({
        nationality: 'Indian',
        maritalStatus: 'SINGLE',
      });

      render(<SectionTab employeeId="emp-1" sectionName="personal" />);

      await waitFor(() => {
        expect(document.getElementById('field-nationality')).not.toBeNull();
        expect(screen.getByTitle('Indian')).toBeDefined();
      });
    });

    it('renders state, permanentState, and emergency relationships as select dropdowns in contact section', async () => {
      vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
      employeeService.section.mockResolvedValueOnce({
        state: 'Maharashtra',
        stateCode: 'MH',
        permanentState: 'Karnataka',
        permanentStateCode: 'KA',
        emergencyContactRelationship: 'Spouse',
        secondaryEmergencyContactRelationship: 'Brother',
      });

      render(<SectionTab employeeId="emp-1" sectionName="contact" />);

      await waitFor(() => {
        expect(document.getElementById('field-state')).not.toBeNull();
        expect(document.getElementById('field-permanentState')).not.toBeNull();
        expect(document.getElementById('field-emergencyContactRelationship')).not.toBeNull();
        expect(document.getElementById('field-secondaryEmergencyContactRelationship')).not.toBeNull();
        expect(screen.getByTitle('Maharashtra')).toBeDefined();
        expect(screen.getByTitle('Karnataka')).toBeDefined();
        expect(screen.getByTitle('Spouse')).toBeDefined();
        expect(screen.getByTitle('Brother')).toBeDefined();
      });
    });
  });
});

