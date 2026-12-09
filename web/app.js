"use strict";

const statuses = {
  new: "Новый", assigned: "Назначен", active: "В поездке", done: "Завершён", canceled: "Отменён",
};
const views = {
  trips: ["Заказы", "Приём заявок и контроль поездок"],
  drivers: ["Водители", "Смены, автомобили и текущая занятость"],
  tariffs: ["Тарифы", "Ставки для расчёта стоимости поездки"],
};
const state = { view: "trips", filter: "all", search: "", trips: [], drivers: [], tariffs: [] };
const view = document.querySelector("#view");
const dialog = document.querySelector("#dialog");
const modalBody = document.querySelector("#modal-body");
const notice = document.querySelector("#notice");
const money = (number) => new Intl.NumberFormat("ru-RU").format(number) + " ₽";
const date = (utc) => new Date(utc.replace(" ", "T") + "Z").toLocaleString("ru-RU", {
  day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit",
});
const escape = (value) => String(value ?? "").replace(/[&<>"']/g, (char) => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
})[char]);
const pill = (key, label = statuses[key]) => `<span class="pill ${key}">${label}</span>`;

async function request(path, data) {
  const options = data === undefined ? {} : { method: "POST", body: new URLSearchParams(data) };
  const response = await fetch("/api/" + path, options);
  const payload = await response.json();
  if (!response.ok) throw new Error(payload.error);
  return payload;
}

function report(message, error = false) {
  notice.textContent = message;
  notice.hidden = !message;
  notice.classList.toggle("error", error);
}

async function refresh() {
  const [trips, drivers, tariffs] = await Promise.all(["trips", "drivers", "tariffs"].map((key) => request(key)));
  Object.assign(state, { trips, drivers, tariffs });
  render();
}

function render() {
  document.querySelector("#page-title").textContent = views[state.view][0];
  document.querySelector("#page-summary").textContent = views[state.view][1];
  document.querySelector("#new-trip").hidden = state.view !== "trips";
  document.querySelectorAll("nav button").forEach((button) => {
    const active = button.dataset.view === state.view;
    button.classList.toggle("selected", active);
    if (active) button.setAttribute("aria-current", "page");
    else button.removeAttribute("aria-current");
  });
  const renderView = { trips: renderTrips, drivers: renderDrivers, tariffs: renderTariffs };
  renderView[state.view]();
}

function renderTrips() {
  const counts = [
    ["Новые заказы", state.trips.filter((trip) => trip.status === "new").length],
    ["На линии", state.trips.filter((trip) => ["assigned", "active"].includes(trip.status)).length],
    ["Свободные водители", state.drivers.filter((driver) => driver.on_shift && !driver.trip_id).length],
    ["Сумма завершённых", money(state.trips.reduce((sum, trip) => sum + (trip.status === "done" ? trip.fare : 0), 0))],
  ];
  view.innerHTML = `
    <div class="metrics">${counts.map(([label, total]) => `<article class="metric"><span>${label}</span><strong>${total}</strong></article>`).join("")}</div>
    <section class="panel">
      <div class="panel-head"><h2>Журнал заказов</h2><input id="search" type="search" aria-label="Поиск по заказам" placeholder="Поиск по заказам" value="${escape(state.search)}"></div>
      <div class="filters" aria-label="Статус заказа">
        ${Object.entries({ all: "Все", ...statuses }).map(([key, title]) =>
          `<button data-filter="${key}" aria-pressed="${key === state.filter}" class="${key === state.filter ? "selected" : ""}">${title}</button>`
        ).join("")}
      </div>
      <div class="table-scroll"><table>
        <thead><tr><th>Заказ</th><th>Пассажир</th><th>Маршрут</th><th>Статус</th><th>Водитель</th><th>Сумма</th><th>Действие</th></tr></thead>
        <tbody id="trip-rows"></tbody>
      </table></div>
    </section>`;
  renderRows();
  view.querySelector("#search").addEventListener("input", (event) => {
    state.search = event.target.value;
    renderRows();
  });
}

function renderRows() {
  const query = state.search.toLocaleLowerCase("ru").trim().replace(/^#/, "");
  const rows = state.trips.filter((trip) =>
    (state.filter === "all" || trip.status === state.filter) &&
    [trip.id, trip.customer, trip.phone, trip.pickup, trip.destination, trip.driver].some((value) =>
      String(value ?? "").toLocaleLowerCase("ru").includes(query)));
  view.querySelector("#trip-rows").innerHTML = rows.map((trip) => `<tr>
    <td><strong class="code">#${trip.id}</strong><small>${date(trip.created_at)}</small></td>
    <td><strong>${escape(trip.customer)}</strong><small>${escape(trip.phone)}</small></td>
    <td class="route"><strong>${escape(trip.pickup)}</strong><small>${escape(trip.destination)}</small></td>
    <td>${pill(trip.status)}</td><td>${escape(trip.driver ?? "—")}<small>${escape(trip.tariff)}</small></td>
    <td class="cost"><strong>${money(trip.fare)}</strong></td>
    <td><button class="secondary" data-trip="${trip.id}" aria-label="Открыть заказ № ${trip.id}">Открыть</button></td>
  </tr>`).join("") || '<tr><td class="empty" colspan="7">Заказы не найдены</td></tr>';
}

function renderDrivers() {
  view.innerHTML = `<section class="panel"><div class="table-scroll"><table>
    <thead><tr><th>Водитель</th><th>Автомобиль</th><th>Тариф</th><th>На линии</th><th>Управление сменой</th></tr></thead>
    <tbody>${state.drivers.map((driver) => `<tr>
      <td><strong>${escape(driver.name)}</strong></td>
      <td>${escape(driver.model)}<small>${escape(driver.plate)}</small></td>
      <td>${escape(driver.tariff)}</td>
      <td>${driver.trip_id ? pill("assigned", "Заказ #" + driver.trip_id) : driver.on_shift ? pill("active", "Свободен") : pill("done", "Вне смены")}</td>
      <td><button class="secondary" data-shift="${driver.id}" ${driver.trip_id ? "disabled" : ""}>${driver.on_shift ? "Закрыть смену" : "Открыть смену"}</button></td>
    </tr>`).join("")}</tbody>
  </table></div></section>`;
}

function renderTariffs() {
  view.innerHTML = `<div class="rates">${state.tariffs.map((rate) => `<article class="rate">
    <h2>${escape(rate.name)}</h2>
    <dl><div><dt>Подача</dt><dd>${money(rate.base)}</dd></div>
    <div><dt>За километр</dt><dd>${money(rate.per_km)}</dd></div>
    <div><dt>За минуту</dt><dd>${money(rate.per_min)}</dd></div>
    <div><dt>Минимум</dt><dd>${money(rate.minimum)}</dd></div></dl>
  </article>`).join("")}</div>`;
}

function openModal(title, content) {
  document.querySelector("#modal-title").textContent = title;
  modalBody.innerHTML = content;
  if (!dialog.open) dialog.showModal();
}

function openNew() {
  openModal("Новый заказ", `<form id="trip-form">
    <div class="fields">
      <label>Пассажир<input name="customer" required maxlength="80" autocomplete="off"></label>
      <label>Телефон<input name="phone" type="tel" required maxlength="25" placeholder="+7 …" autocomplete="off"></label>
      <label>Адрес подачи<input name="pickup" required maxlength="180" autocomplete="off"></label>
      <label>Адрес назначения<input name="destination" required maxlength="180" autocomplete="off"></label>
      <label>Тариф<select name="tariff">${state.tariffs.map((rate) => `<option value="${escape(rate.id)}">${escape(rate.name)}</option>`).join("")}</select></label>
      <label>Расстояние, км<input name="distance" inputmode="decimal" required pattern="[0-9]{1,3}([.,][0-9]{1,3})?" placeholder="Например, 5,6"></label>
      <label>Время, мин<input name="minutes" type="number" min="1" max="1440" step="1" required></label>
    </div>
    <p class="feedback" role="alert"></p>
    <div class="quote"><output aria-live="polite"></output><button type="button" id="quote-btn" class="secondary">Рассчитать</button><button type="submit" class="primary">Создать заказ</button></div>
  </form>`);
  const form = modalBody.querySelector("form");
  const output = form.querySelector("output");
  const feedback = form.querySelector(".feedback");
  const fareFields = ["tariff", "distance", "minutes"];
  form.addEventListener("input", (event) => {
    if (fareFields.includes(event.target.name)) output.textContent = "";
  });
  form.querySelector("#quote-btn").addEventListener("click", async () => {
    const data = Object.fromEntries(new FormData(form));
    feedback.textContent = "";
    try {
      const result = await request("quote", data);
      if (fareFields.every((name) => form.elements[name].value === data[name])) output.textContent = money(result.fare);
    } catch (error) { feedback.textContent = error.message; }
  });
  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    const button = event.submitter;
    button.disabled = true;
    feedback.textContent = "";
    try {
      const [trip] = await request("trips", new FormData(form));
      dialog.close();
      state.filter = "all";
      state.search = "";
      report("Создан заказ № " + trip.id);
      await refresh();
    } catch (error) {
      feedback.textContent = error.message;
      if (!dialog.open) report(error.message, true);
    } finally { button.disabled = false; }
  });
}

async function openTrip(id) {
  const trip = state.trips.find((item) => item.id === id);
  const events = await request("events?id=" + id);
  const action = { new: ["assign", "Назначить водителя"], assigned: ["start", "Начать поездку"], active: ["finish", "Завершить поездку"] }[trip.status];
  const fields = [
    ["Пассажир", trip.customer], ["Телефон", trip.phone], ["Подача", trip.pickup],
    ["Назначение", trip.destination], ["Тариф", trip.tariff], ["Маршрут", `${trip.distance_m / 1000} км · ${trip.minutes} мин`],
    ["Водитель и автомобиль", trip.driver ? `${trip.driver}, ${trip.vehicle}, ${trip.plate}` : "Не назначен"], ["Стоимость", money(trip.fare)],
  ];
  openModal("Заказ № " + id, `${pill(trip.status)}
    <div class="details">${fields.map(([label, value]) => `<div><small>${label}</small>${escape(value)}</div>`).join("")}</div>
    <div class="history"><strong>История статусов</strong><ul>${events.map((event) => `<li>${date(event.at)} · ${statuses[event.status]}</li>`).join("")}</ul></div>
    <p class="feedback" role="alert"></p>
    ${action ? `<div class="actions"><button type="button" class="danger" data-action="cancel">Отменить заказ</button>
       <button type="button" class="primary" data-action="${action[0]}">${action[1]}</button></div>` : ""}`);
  modalBody.querySelectorAll("[data-action]").forEach((button) => button.addEventListener("click", async () => {
    if (button.dataset.action === "cancel" && !window.confirm("Отменить этот заказ?")) return;
    const buttons = [...modalBody.querySelectorAll("[data-action]")];
    buttons.forEach((actionButton) => { actionButton.disabled = true; });
    try {
      await request("status", { id, action: button.dataset.action });
      await refresh();
      if (dialog.open) await openTrip(id);
    } catch (error) {
      modalBody.querySelector(".feedback").textContent = error.message;
    } finally {
      buttons.forEach((actionButton) => { actionButton.disabled = false; });
    }
  }));
}

view.addEventListener("click", async (event) => {
  const button = event.target.closest("button");
  if (!button) return;
  if (button.dataset.filter) {
    state.filter = button.dataset.filter;
    view.querySelectorAll("[data-filter]").forEach((option) => {
      option.classList.toggle("selected", option === button);
      option.setAttribute("aria-pressed", String(option === button));
    });
    renderRows();
  }
  try {
    if (button.dataset.trip) {
      button.disabled = true;
      await openTrip(Number(button.dataset.trip));
    }
    if (button.dataset.shift) {
      button.disabled = true;
      const driver = state.drivers.find((item) => item.id === Number(button.dataset.shift));
      await request("shift", { id: driver.id, on_shift: driver.on_shift ? 0 : 1 });
      await refresh();
      report("Смена обновлена");
    }
  } catch (error) { report(error.message, true); }
  finally { if (button.dataset.trip || button.dataset.shift) button.disabled = false; }
});

document.querySelector("nav").addEventListener("click", (event) => {
  const button = event.target.closest("[data-view]");
  if (!button) return;
  state.view = button.dataset.view;
  report("");
  render();
});
document.querySelector("#new-trip").addEventListener("click", openNew);
dialog.querySelector(".close").addEventListener("click", () => dialog.close());
refresh().catch((error) => report(error.message, true));
