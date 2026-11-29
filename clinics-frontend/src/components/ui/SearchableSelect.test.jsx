import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import SearchableSelect from './SearchableSelect';

const TYPES = ['Clinical', 'Diagnostic', 'Support', 'Ancillary', 'Other'].map((t) => ({ value: t.toUpperCase(), label: t }));

// The open list is drawn outside the field (a portal on <body>), so a dialog's scroll area cannot cut it off.
describe('SearchableSelect floating list', () => {
  const open = (props = {}) => {
    const onChange = vi.fn();
    const { container } = render(
      <div className="zu-modal-body" style={{ overflow: 'auto', maxHeight: 80 }}>
        <SearchableSelect options={TYPES} value="CLINICAL" onChange={onChange} {...props} />
      </div>
    );
    fireEvent.click(container.querySelector('.hms-select__trigger'));
    return { onChange, container };
  };

  it('renders every option outside the field and the dialog body', () => {
    const { container } = open();
    const list = document.body.querySelector('.hms-select__dropdown.is-floating');
    expect(list).toBeTruthy();
    expect(container.contains(list)).toBe(false);
    expect(screen.getAllByRole('listitem').map((li) => li.textContent))
      .toEqual(['Clinical', 'Diagnostic', 'Support', 'Ancillary', 'Other']);
  });

  it('picking an option selects it even though the click lands outside the field', () => {
    const { onChange } = open();
    const support = screen.getByText('Support');
    fireEvent.mouseDown(support);            // the outside-click check runs on mousedown first
    fireEvent.click(support);
    expect(onChange).toHaveBeenCalledWith('SUPPORT');
    expect(document.body.querySelector('.hms-select__dropdown')).toBeNull();
  });

  it('a click elsewhere closes it; scrolling inside the list does not', () => {
    open();
    const list = document.body.querySelector('.hms-select__dropdown');
    fireEvent.scroll(list.querySelector('.hms-select__list'));
    expect(document.body.querySelector('.hms-select__dropdown')).toBeTruthy();
    fireEvent.mouseDown(document.body);
    expect(document.body.querySelector('.hms-select__dropdown')).toBeNull();
  });
});
