const SIGNUP_PASSWORD_REGEX = /^(?=.*[A-Za-z])(?=.*\d).{8,100}$/;

/**
 * Validates signup password against backend SignupRequest constraints:
 * non-empty, 8..100 characters, at least one letter and one digit.
 */
export function validateSignupPassword(password) {
  if (!password) return 'Password is required.';
  if (password.length < 8) return 'Password must be at least 8 characters.';
  if (password.length > 100) return 'Password must be at most 100 characters.';
  if (!SIGNUP_PASSWORD_REGEX.test(password)) {
    return 'Password must contain at least one letter and one digit.';
  }
  return '';
}
