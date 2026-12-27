// Match native grouped disclosures in browsers without details[name] support.
const features = document.querySelectorAll('.selector details');
for (const item of features) {
  item.addEventListener('toggle', () => {
    if (!item.open) return;
    for (const other of features) {
      if (item !== other) other.open = false;
    }
  });
  const title = item.querySelector('summary');
  title.addEventListener('click', () => {
    // When the previous screenshot collapses, keep the chosen heading visible.
    if (!item.open && matchMedia('(max-width: 700px)').matches) {
      requestAnimationFrame(() => {
        if (title.getBoundingClientRect().top < 0) title.scrollIntoView({block: 'start'});
      });
    }
  });
}

const copy = document.querySelector('#copy');
const status = document.querySelector('#copy-status');
if (navigator.clipboard && window.isSecureContext) {
  copy.hidden = false;
  copy.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(document.querySelector('.hash code').textContent);
      status.textContent = 'Copied';
    } catch {
      status.textContent = 'Select and copy the code above.';
    }
  });
}
