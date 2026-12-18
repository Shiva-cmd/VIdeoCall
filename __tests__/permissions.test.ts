import { formatCallDuration, validateHostInput } from '../src/utils/permissions';

describe('validateHostInput', () => {
  it('accepts valid IPv4 address and port', () => {
    expect(validateHostInput('192.168.43.1', '8888')).toEqual({
      valid: true,
      ip: '192.168.43.1',
      port: 8888,
    });
  });

  it('rejects empty IP address', () => {
    const res = validateHostInput('   ', '8888');
    expect(res.valid).toBe(false);
    expect(res.error).toMatch(/required/i);
  });

  it('rejects malformed IPv4 address', () => {
    const res = validateHostInput('999.168.1.1', '8888');
    expect(res.valid).toBe(false);
    expect(res.error).toMatch(/valid IPv4/i);
  });

  it('rejects out-of-range port', () => {
    const res = validateHostInput('192.168.1.5', '70000');
    expect(res.valid).toBe(false);
    expect(res.error).toMatch(/Port/i);
  });
});

describe('formatCallDuration', () => {
  it('formats seconds as MM:SS', () => {
    expect(formatCallDuration(0)).toBe('00:00');
    expect(formatCallDuration(9)).toBe('00:09');
    expect(formatCallDuration(125)).toBe('02:05');
  });
});
