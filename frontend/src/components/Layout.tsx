import { Link, NavLink, Outlet } from 'react-router-dom';
import { canOrganize, useAuth } from '../auth/AuthContext';

export function Layout() {
  const { user, signOut } = useAuth();

  return (
    <div className="shell">
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <header className="masthead">
        <Link className="wordmark" to="/">
          SeatSurge
        </Link>
        <nav className="masthead__nav" aria-label="Main">
          <NavLink to="/" end>
            Events
          </NavLink>
          {user && <NavLink to="/orders">My orders</NavLink>}
          {canOrganize(user) && <NavLink to="/organizer">Organizer</NavLink>}
        </nav>
        <div className="masthead__account">
          {user ? (
            <>
              <span className="masthead__name">{user.displayName}</span>
              <button className="button button--quiet" type="button" onClick={signOut}>
                Sign out
              </button>
            </>
          ) : (
            <Link className="button button--quiet" to="/sign-in">
              Sign in
            </Link>
          )}
        </div>
      </header>
      <main id="main" className="page">
        <Outlet />
      </main>
    </div>
  );
}
