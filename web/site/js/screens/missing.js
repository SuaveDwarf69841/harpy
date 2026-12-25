import { Empty, Screen, html } from '../ui.js';

/** A record that has gone, perhaps because it was deleted on the phone. */
export const Missing = () => html`<${Screen} title="Not here any more" back="home"><${Empty} title="This isn’t here any more" action=${{ label: 'Go to Home', href: '#/home' }}>It may have been deleted, here or on the phone.<//><//>`;
