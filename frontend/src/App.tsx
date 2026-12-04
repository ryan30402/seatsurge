import { Link, Route, Routes } from 'react-router-dom';
import { RequireAuth } from './auth/RequireAuth';
import { Layout } from './components/Layout';
import { CheckoutPage } from './pages/CheckoutPage';
import { EventPage } from './pages/EventPage';
import { EventsPage } from './pages/EventsPage';
import { OrdersPage } from './pages/OrdersPage';
import { OrganizerPage } from './pages/OrganizerPage';
import { SignInPage } from './pages/SignInPage';

export function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<EventsPage />} />
        <Route path="events/:eventId" element={<EventPage />} />
        <Route path="sign-in" element={<SignInPage />} />
        <Route element={<RequireAuth />}>
          <Route path="orders" element={<OrdersPage />} />
          <Route path="orders/:orderId" element={<CheckoutPage />} />
        </Route>
        <Route element={<RequireAuth organizer />}>
          <Route path="organizer" element={<OrganizerPage />} />
        </Route>
        <Route path="*" element={<NotFound />} />
      </Route>
    </Routes>
  );
}

function NotFound() {
  return (
    <header className="page-head">
      <h1 className="display">Nothing here</h1>
      <p className="lede">
        That address does not match a page. <Link to="/">See what is on sale</Link>
      </p>
    </header>
  );
}
