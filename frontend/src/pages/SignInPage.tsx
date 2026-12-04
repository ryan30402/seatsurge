import { useState, type FormEvent } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field } from '../components/Field';
import { Notice } from '../components/Notice';
import { describeError } from '../lib/messages';

type Mode = 'sign-in' | 'register';

export function SignInPage() {
  const { user, signIn, register } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const returnTo = (location.state as { from?: string } | null)?.from ?? '/';

  const [mode, setMode] = useState<Mode>('sign-in');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [error, setError] = useState<unknown>(null);
  const [submitting, setSubmitting] = useState(false);

  if (user) return <Navigate to={returnTo} replace />;

  const fieldErrors = error instanceof ApiError ? error.fieldErrors : {};

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    setSubmitting(true);
    setError(null);
    try {
      if (mode === 'sign-in') await signIn(email, password);
      else await register(email, password, displayName);
      navigate(returnTo, { replace: true });
    } catch (cause) {
      setError(cause);
    } finally {
      setSubmitting(false);
    }
  }

  function fillDemo(demoEmail: string, demoPassword: string) {
    setMode('sign-in');
    setEmail(demoEmail);
    setPassword(demoPassword);
    setError(null);
  }

  return (
    <div className="auth">
      <header className="page-head">
        <h1 className="display">{mode === 'sign-in' ? 'Sign in' : 'Create an account'}</h1>
      </header>

      <form className="form" onSubmit={handleSubmit} noValidate>
        {mode === 'register' && (
          <Field label="Name" error={fieldErrors.displayName}>
            <input
              value={displayName}
              onChange={(e) => setDisplayName(e.target.value)}
              autoComplete="name"
              required
            />
          </Field>
        )}
        <Field label="Email" error={fieldErrors.email}>
          <input
            type="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            autoComplete="email"
            required
          />
        </Field>
        <Field
          label="Password"
          error={fieldErrors.password}
          help={mode === 'register' ? 'At least 8 characters.' : undefined}
        >
          <input
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            autoComplete={mode === 'sign-in' ? 'current-password' : 'new-password'}
            required
          />
        </Field>

        {error !== null && <Notice tone="error">{describeError(error)}</Notice>}

        <button className="button button--primary" type="submit" disabled={submitting}>
          {submitting ? 'One moment…' : mode === 'sign-in' ? 'Sign in' : 'Create account'}
        </button>
        <button
          className="button button--quiet"
          type="button"
          onClick={() => {
            setMode(mode === 'sign-in' ? 'register' : 'sign-in');
            setError(null);
          }}
        >
          {mode === 'sign-in' ? 'New here? Create an account' : 'Have an account? Sign in'}
        </button>
      </form>

      <section className="demo-accounts">
        <h2>Demo accounts</h2>
        <p className="quiet">Created automatically when the server starts with demo data.</p>
        <ul>
          <li>
            <button type="button" className="button" onClick={() => fillDemo('buyer@seatsurge.dev', 'buyer12345')}>
              Use the buyer account
            </button>
          </li>
          <li>
            <button
              type="button"
              className="button"
              onClick={() => fillDemo('organizer@seatsurge.dev', 'organizer123')}
            >
              Use the organizer account
            </button>
          </li>
        </ul>
      </section>
    </div>
  );
}
