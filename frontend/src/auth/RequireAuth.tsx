import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { canOrganize, useAuth } from './AuthContext';

/**
 * Route guard. Purely a convenience for honest users: it sends them to sign in and
 * back again. The API enforces the same rules on every request, so bypassing this in
 * the browser gets nobody anywhere.
 */
export function RequireAuth({ organizer = false }: { organizer?: boolean }) {
  const { user } = useAuth();
  const location = useLocation();

  if (!user) return <Navigate to="/sign-in" replace state={{ from: location.pathname }} />;
  if (organizer && !canOrganize(user)) return <Navigate to="/" replace />;
  return <Outlet />;
}
