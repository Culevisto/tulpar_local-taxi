import type { ComplaintCategory, ErrorCode, TripStatus } from '../api/types';

const errors: Record<ErrorCode | 'NETWORK' | 'UNKNOWN', string> = {
  VALIDATION_ERROR: 'Please check the highlighted data and try again.',
  INVALID_KG_PHONE: 'Enter a valid Kyrgyz mobile number, for example 0700 12-34-56.',
  OUTSIDE_SERVICE_AREA: 'This point is outside the Bishkek service area.',
  UNAUTHORIZED: 'Please sign in again.',
  INVALID_CREDENTIALS: 'Wrong email or password.',
  OTP_INVALID: 'Wrong code. Check the digits or request a new one.',
  OTP_EXPIRED: 'The code has expired. Request a new one.',
  REFRESH_TOKEN_INVALID: 'Your session has ended. Please sign in again.',
  FORBIDDEN: 'You do not have access to this action.',
  ACCOUNT_BLOCKED: 'Your account is suspended or blocked.',
  WOMEN_OPTION_NOT_ELIGIBLE: 'The WOMEN option is available only to female passengers.',
  DRIVER_NOT_VERIFIED: 'The driver is not verified.',
  B2B_ORG_MEMBERSHIP_REQUIRED: 'You are not an active member of this organization.',
  RESOURCE_NOT_FOUND: 'Nothing was found. It may have been removed.',
  ACTIVE_TRIP_ALREADY_EXISTS: 'You already have an active trip.',
  QUOTE_EXPIRED: 'The locked price has expired. Refresh the quote.',
  OFFER_EXPIRED_OR_TAKEN: 'This offer is no longer available.',
  INVALID_TRIP_TRANSITION: 'This action is not possible in the current trip state.',
  TRIP_CANCELLATION_THRESHOLD_EXCEEDED: 'Cannot cancel after 50% route progress.',
  RATING_ALREADY_SUBMITTED: 'You have already rated this trip.',
  IDEMPOTENCY_CONFLICT: 'The request changed while it was being sent. Please try again.',
  SHARE_LINK_REVOKED_OR_EXPIRED: 'This link was revoked or has expired.',
  RATE_LIMIT_EXCEEDED: 'Too many attempts. Please wait a little.',
  ROUTING_SERVICE_UNAVAILABLE: 'The service is temporarily unavailable. Try again in a minute.',
  INTERNAL_SERVER_ERROR: 'Something went wrong on the server. Try again.',
  NETWORK: 'No connection. Check the internet and try again.',
  UNKNOWN: 'Unexpected server response. Try again.',
};
const status: Record<TripStatus, string> = {
  CREATED: 'Trip created', SEARCHING_DRIVER: 'Searching driver', DRIVER_ASSIGNED: 'Driver assigned', DRIVER_EN_ROUTE: 'Driver en route',
  DRIVER_ARRIVED: 'Driver arrived', IN_PROGRESS: 'In progress', COMPLETED: 'Completed', CANCELLED: 'Cancelled', NO_DRIVER_FOUND: 'No driver found',
};

export const en = {
  errors, status,
  common: {
    retry: 'Try again', close: 'Close', loading: 'Loading…', cancel: 'Back', save: 'Save', min: 'min', km: 'km', openTrip: 'Open active trip',
    theme: 'Toggle dark or light mode', language: 'Language', notFound: 'Page not found', toBooking: 'Go to booking', skip: 'Skip to content', requestId: 'Request',
  },
  nav: { booking: 'Booking Map', active: 'Active Trip', history: 'Trip History', profile: 'Profile' },
  login: {
    title: 'Sign in to Tulpar', subtitle: 'Hyper-local rides & B2B delivery in Bishkek', phoneLabel: 'Phone number', sendOtp: 'Send OTP Code',
    otpTitle: 'Enter 6-digit code', otpSentTo: 'Code sent to', resendIn: 'Resend in', resendNow: 'Resend code', verify: 'Verify & Continue',
    changePhone: 'Change phone', errorTitle: 'Too many attempts', errorDesc: 'Please wait before requesting another OTP code:', mapTag: 'Ala-Too Square · Bishkek',
    newUser: 'You are new here. Tell us your name to create an account.', firstName: 'First name', lastName: 'Last name', gender: 'Gender',
    genders: { FEMALE: 'Female', MALE: 'Male', UNSPECIFIED: 'Prefer not to say' },
    genderHint: 'The WOMEN Safety option works only for female passengers. Gender cannot be changed later in the app.',
    required: 'Fill in this field', notCommuter: 'This number belongs to a driver account. This site is for passengers.',
    testHint: 'Test mode: any code request works with 123456. Try 0700 12-34-56, 0700 65-43-21, or any other number to register.',
  },
  booking: {
    tabSingle: 'SINGLE', tabB2b: 'B2B_BATCH', orgLocked: 'Auto-locked to ORGANIZATION_INVOICE', stops: 'stops', pickup: 'Pickup EntryPoint', dropoff: 'Drop-off',
    stop: 'Stop', addStop: 'Add stop', removeStop: 'Remove stop', waypointPickup: 'Pick up', waypointDropoff: 'Drop off',
    searchPlaceholder: 'Search address or place', searchEmpty: 'Nothing found. Try another name or pick a point on the map.', minChars: 'Type at least 2 characters',
    pickOnMap: 'Pick on map', pickHint: 'Tap the map to set the point', stopPicking: 'Cancel picking', myLocation: 'My location', geoDenied: 'Could not get your location. Search for an address instead.',
    clear: 'Clear', gatesNearby: 'EntryPoints nearby', code: 'Code',
    carClass: 'Vehicle Class', carsNearby: 'nearby', noCars: 'No cars nearby', noCarsHint: 'There are no free cars of this class nearby. Choose another class or the search may end right away.', womenTitle: 'WOMEN Safety', womenDesc: 'Verified female driver + female passenger',
    womenNotEligible: 'Available only to female passengers', payment: 'Payment Method', comment: 'Comment for the driver', commentPlaceholder: 'Waiting by the blue gate',
    quote: 'Locked Quote', traffic: { TOMTOM_LIVE: 'Traffic: TomTom Live', HISTORICAL_PROFILE: 'Traffic: usual for this time', SYNTHETIC_FALLBACK: 'Traffic: estimate' },
    congestion: { FREE_FLOW: 'free roads', MODERATE: 'moderate traffic', HEAVY: 'heavy traffic', SEVERE: 'severe traffic' },
    expired: 'Quote expired', refreshQuote: 'Refresh Quote', baseFare: 'Base & distance', timeFare: 'Time', trafficAdj: 'Live traffic', multiStop: 'Extra stops', total: 'Total',
    confirmRide: 'Confirm Ride', trafficOverlay: 'Traffic Overlay', trafficFailed: 'Traffic unavailable', trafficNone: 'No live traffic data', straightLine: 'The line on the map is approximate: the exact street route is not available now.', chooseRoute: 'Choose pickup and drop-off to see the price.',
    chooseStops: 'Fill in all stops to see the price.', noOrgTitle: 'Business trips need an organization', noOrgDesc: 'Your account is not linked to an organization. Ask your company manager to add your phone number.',
    activeExists: 'You already have an active trip.', schematic: 'Schematic map',
  },
  active: {
    driverPending: 'Looking for a driver near you', driverPendingDesc: 'Keep this page open or come back later: the search continues.', eta: 'ETA', etaPickup: 'Driver arrives in', etaDrop: 'Arrival in', call: 'Call driver',
    arrived: 'The driver is waiting for you', routeProgress: 'Route Progress', cancelBtn: 'Cancel Ride', cancelDisabledHint: 'Cannot cancel after 50% route progress',
    btnQr: 'Mock QR', btnShare: 'Share Trip', btnRate: 'Rate & Report', reconnecting: 'Connection lost. Reconnecting…', route: 'Route',
    emptyTitle: 'No active trip', emptyDesc: 'Book a ride and follow it here in real time.', payment: 'Payment',
    paymentStatus: { PENDING: 'PENDING', PAID: 'PAID', FAILED: 'FAILED', REFUNDED: 'REFUNDED' },
    cashHint: 'Pay the driver in cash. The driver confirms the payment.', qrHint: 'The QR code opens when the trip starts.', invoiceHint: 'Your organization pays by invoice.', payNow: 'Pay by QR',
    doneTitle: 'You have arrived', cancelledTitle: 'Trip cancelled', cancelledDesc: 'You can book a new ride at any time.', noDriverTitle: 'No driver found', noDriverDesc: 'All drivers are busy right now. Try again or choose another class.',
    bookAgain: 'Book a new ride', rate: 'Rate the trip', rated: 'Already rated', report: 'Report a problem', womenBadge: 'WOMEN Safety',
  },
  cancel: {
    title: 'Cancel this ride?', subtitle: 'Please tell us why.', confirm: 'Yes, cancel ride', keep: 'Keep the ride', other: 'Other reason', otherPlaceholder: 'Write the reason',
    reasons: ['Plans changed', 'Waiting too long', 'Wrong address'], done: 'Trip cancelled',
  },
  qr: {
    title: 'Scan to Pay (Mock QR)', subtitle: 'Test payment. No real money is charged.', success: 'Simulate successful payment', failed: 'Simulate failed payment', paid: 'Payment received', failedMsg: 'Payment failed. Create a new code and try again.',
    expired: 'The QR code has expired', renew: 'New QR code', forbidden: 'Test payment is switched off on this server.',
  },
  share: {
    title: 'Share Live Trip Link', desc: 'Recipients can track ETA and vehicle plate without signing in. Phone numbers are never shared.', create: 'Create link', copy: 'Copy Link', copied: 'Link copied', copyFailed: 'Could not copy. Select the link and copy it manually.',
    revoke: 'Revoke Link', revoked: 'Link revoked', open: 'Open', validUntil: 'Valid until', hidden: 'A link is already active, but its address is not shown again. Create a new one if you need it.',
  },
  rate: {
    title: 'Rate Your Trip', subtitle: 'How was your ride?', tabRate: 'Rate', tabReport: 'Report', star: 'Stars', comment: 'Comment (optional)', submit: 'Submit Feedback', done: 'Thank you for your rating', onlyCompleted: 'You can rate the trip after it is completed.',
    complaintLabel: 'Describe the issue', complaintPlaceholder: 'Describe any issue with the route, timing, or vehicle...', category: 'Category', categories: { SAFETY: 'Safety', BEHAVIOR: 'Behaviour', ROUTE: 'Route', PAYMENT: 'Payment', VEHICLE: 'Vehicle', OTHER: 'Other' } as Record<ComplaintCategory, string>, length: 'From 5 to 2000 characters', submitComplaint: 'Submit Complaint', complaintDone: 'Complaint submitted',
  },
  history: {
    title: 'Trip History', subtitle: 'Past rides and B2B multi-stop deliveries in Bishkek', all: 'All', completed: 'Completed', cancelled: 'Cancelled', noDriver: 'No driver', b2b: 'B2B Batch',
    emptyTitle: 'No trips yet', emptyDesc: 'Book your first ride across Bishkek with locked upfront pricing.', emptyCta: 'Book your first ride', emptyFilter: 'No trips with this filter', emptyFilterB2b: 'No B2B trips among the loaded ones. Load more to keep looking.',
    loadMore: 'Load More', receipt: 'Receipt & Complaint', tripId: 'Trip ID', date: 'Date', driver: 'Driver', plate: 'Plate', carClass: 'Class', finished: 'Finished', barrier: 'EntryPoint Barrier Code', payment: 'Payment',
  },
  profile: {
    title: 'Profile', subtitle: 'Your passenger account', edit: 'Edit name', phone: 'Phone', gender: 'Gender', rating: 'Rating', noRating: 'No ratings yet', organization: 'Organization', noOrganization: 'Not linked', women: 'WOMEN Safety', eligible: 'Available', notEligible: 'Not available',
    saved: 'Profile saved', logout: 'Sign out', language: 'App language', trips: 'ratings',
  },
  track: {
    badge: 'Live Shared Trip', privacy: 'Privacy active · Phone numbers hidden', eta: 'Estimated arrival', etaPickup: 'Driver reaches pickup in', completedTitle: 'Trip Completed', completedAt: 'Trip Completed at', completedSub: 'The passenger has arrived.', cancelledTitle: 'Trip cancelled', cancelledSub: 'This trip was cancelled.', noDriverSub: 'The trip did not start: no driver was available.',
    goneTitle: 'Link is no longer active', goneSub: 'The link was revoked or has expired. Ask the passenger for a new one.', missingTitle: 'Link not found', missingSub: 'Check that you copied the whole link.', driver: 'Driver', vehicle: 'Vehicle', plate: 'Plate', waiting: 'Waiting for a driver',
  },
  test: {
    title: 'Test mode', desc: 'There is no real server. All data is made up and stored only in this browser.', next: 'Next trip', nextNormal: 'Full trip', nextNoDriver: 'No driver', nextCancel: 'Driver cancels', speed: 'Trip speed', normal: 'Normal (~100 s)', fast: 'Fast ×4',
    quote: 'Price lock', quote5: '5 min', quote15: '15 sec', offline: 'Turn off the internet', error: 'Next request returns an error', none: 'No error', expire: 'Expire access token', expired: 'Token expired. The next request will refresh it.', reset: 'Reset all test data',
  },
};
export type Dict = typeof en;
