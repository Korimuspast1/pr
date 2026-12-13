#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
generate_dataset.py — генератор синтетического мультиязычного корпуса (EN/RU).

Создаёт произвольные объёмы текстов четырёх типов:
  prose    — связные тексты/статьи (для предобучения LM)
  qa       — вопросы и ответы (согласованные пары «факт → вопрос → ответ»)
  dialog   — диалоги из нескольких реплик
  instruct — пары «инструкция → ответ» (для fine-tuning)

Примеры:
  # 1 миллион слов пополам EN/RU, в JSONL
  python3 generate_dataset.py --words 1000000 --lang both --out data/synthetic

  # 1 миллиард русских слов в плоский текст (нужно ~6-7 ГБ на диске)
  python3 generate_dataset.py --words 1000000000 --lang ru --format txt --out /tmp/ru_1b.txt

  # только диалоги и инструкции, английский
  python3 generate_dataset.py --words 500000 --lang en --types dialog,instruct --out data/en_extras

Выход: <out>.jsonl[.gz] или <out>.txt[.gz] + <out>.stats.json
Только стандартная библиотека Python 3.8+. Сид делает генерацию воспроизводимой.
"""

import argparse
import gzip
import json
import random
import re
import sys
import time

SLOT_RE = re.compile(r"\{(\w+)\}")
A_AN_RE = re.compile(r"\b([Aa]) ([aeiou])")

# --------------------------------------------------------------------------
#  Словарные пулы
# --------------------------------------------------------------------------

EN = {
    "NAME_M": ["James", "Michael", "Robert", "David", "Daniel", "Andrew", "Thomas",
               "William", "Alexander", "Marcus", "Ethan", "Lucas", "Henry", "Samuel",
               "Nathan", "Victor", "George", "Peter"],
    "NAME_F": ["Maria", "Anna", "Elena", "Sophia", "Olivia", "Emma", "Natalie",
               "Irina", "Catherine", "Laura", "Sarah", "Rachel", "Julia", "Helen",
               "Diana", "Alice", "Victoria", "Sofia"],
    "CITY": ["New York", "Chicago", "Boston", "Seattle", "Austin", "Denver", "Atlanta",
             "Miami", "Portland", "San Diego", "Nashville", "Phoenix", "Detroit",
             "Dallas", "Philadelphia", "Minneapolis", "Orlando", "Pittsburgh"],
    "COUNTRY": ["the United States", "Canada", "Germany", "France", "Japan", "Brazil",
                "Australia", "India", "Italy", "Spain", "South Korea", "the United Kingdom"],
    "ORG": ["the university", "the research center", "the local museum", "the city council",
            "the engineering team", "the medical institute", "the design studio",
            "the national library", "the technology lab", "the community foundation",
            "the transport company", "the agricultural school"],
    "YEAR": [str(y) for y in range(1850, 2031)],
    "NUM": [str(n) for n in range(2, 61)],
    "PCT": [str(n) for n in range(1, 100)],
    "SEASON": ["spring", "summer", "autumn", "winter"],
    "FIELD": ["biology", "computer science", "history", "physics", "medicine",
              "economics", "linguistics", "architecture", "ecology", "astronomy",
              "psychology", "agriculture", "robotics", "geology", "music"],
    "ACTIVITY": ["reading", "exercise", "walking outdoors", "learning languages",
                 "cooking at home", "studying new technologies", "volunteering",
                 "team sports", "gardening", "planning your week"],
    "EVENT": ["annual festival", "city exhibition", "research conference",
              "public competition", "cultural program", "international forum",
              "charity marathon", "science fair"],
    "ADJ": ["modern", "historic", "careful", "bright", "quiet", "complex",
            "popular", "ancient", "green", "efficient", "creative", "rare",
            "famous", "growing", "independent", "detailed"],
    "ADJ2": ["efficient", "reliable", "surprising", "effective", "flexible",
             "impressive", "affordable", "diverse", "practical", "remarkable",
             "stable", "innovative"],
    "NOUN": ["project", "library", "market", "system", "garden", "museum",
             "bridge", "program", "factory", "harbor", "theater", "institute",
             "tower", "valley", "station", "monument"],
    "NOUN_PL": ["students", "researchers", "farmers", "engineers", "visitors",
                "children", "artists", "residents", "tourists", "volunteers",
                "musicians", "designers", "teachers", "athletes"],
    "NOUN_PL2": ["rare plants", "old traditions", "local products", "new materials",
                 "public services", "cultural events", "wild animals", "ancient texts"],
    "OBJECT": ["a new tool", "a mobile application", "an electric bus", "a water filter",
               "a teaching method", "a database", "a solar panel", "a medical device",
               "an online course", "a planting system"],
    "OBJECT_PL": ["new tools", "educational games", "medical devices", "solar panels",
                  "recycled materials", "smart sensors", "wooden instruments",
                  "language courses"],
}

RU = {
    "NAME_M": ["Александр", "Михаил", "Дмитрий", "Сергей", "Андрей", "Иван",
               "Николай", "Павел", "Виктор", "Артём", "Кирилл", "Роман",
               "Егор", "Антон", "Владимир", "Максим"],
    "NAME_F": ["Анна", "Мария", "Елена", "Ольга", "Наталья", "Ирина", "Татьяна",
               "Екатерина", "Светлана", "Юлия", "Дарья", "Ксения", "Вера",
               "Полина", "Алина", "Софья"],
    "CITY_PREP": ["в Москве", "в Санкт-Петербурге", "в Новосибирске", "в Казани",
                  "в Екатеринбурге", "в Нижнем Новгороде", "в Самаре", "в Омске",
                  "в Ростове-на-Дону", "в Уфе", "в Красноярске", "в Перми",
                  "в Воронеже", "во Владивостоке", "в Калининграде", "в Туле"],
    "CITY_ACC": ["в Москву", "в Санкт-Петербург", "в Новосибирск", "в Казань",
                 "в Екатеринбург", "в Нижний Новгород", "в Самару", "в Омск",
                 "в Ростов-на-Дону", "в Уфу", "в Красноярск", "в Пермь",
                 "в Воронеж", "во Владивосток", "в Калининград", "в Тулу"],
    "COUNTRY_PREP": ["в России", "в Канаде", "в Германии", "во Франции", "в Японии",
                     "в Бразилии", "в Австралии", "в Индии", "в Италии", "в Испании"],
    "ORG_PREP": ["университете", "исследовательском центре", "местном музее",
                 "городской администрации", "инженерной команде", "медицинском институте",
                 "дизайнерской студии", "национальной библиотеке", "технологической лаборатории",
                 "общественном фонде", "транспортной компании", "сельскохозяйственной школе"],
    "ORG_GEN": ["университета", "исследовательского центра", "музея", "администрации",
                "медицинского института", "библиотеки", "технологической лаборатории",
                "общественного фонда", "транспортной компании"],
    "YEAR": [str(y) for y in range(1850, 2031)],
    "NUM": [str(n) for n in range(2, 61)],
    "PCT": [str(n) for n in range(1, 100)],
    "SEASON_RU": ["весной", "летом", "осенью", "зимой"],
    "FIELD_NOM": ["биология", "информатика", "история", "физика", "медицина",
                  "экономика", "лингвистика", "архитектура", "экология", "астрономия",
                  "психология", "робототехника", "геология", "музыка"],
    "FIELD_ACC": ["биологию", "информатику", "историю", "физику", "медицину",
                  "экономику", "лингвистику", "архитектуру", "экологию", "астрономию",
                  "психологию", "робототехнику", "геологию", "музыку"],
    "FIELD_GEN": ["биологии", "информатики", "истории", "физики", "медицины",
                  "экономики", "лингвистики", "архитектуры", "экологии", "астрономии",
                  "психологии", "робототехники", "геологии", "музыки"],
    "FIELD_INST": ["с биологией", "с информатикой", "с историей", "с физикой",
                   "с медициной", "с экономикой", "с лингвистикой", "с архитектурой",
                   "с экологией", "с астрономией", "с психологией", "с робототехникой",
                   "с геологией", "с музыкой"],
    "FIELD_O": ["о биологии", "об информатике", "об истории", "о физике", "о медицине",
                "об экономике", "о лингвистике", "об архитектуре", "об экологии",
                "об астрономии", "о психологии", "о робототехнике", "о геологии", "о музыке"],
    "ACTIVITY": ["чтению", "занятиям спортом", "прогулкам на свежем воздухе",
                 "изучению языков", "домашней готовке", "волонтёрству",
                 "командным видам спорта", "садоводству", "планированию дел"],
    "VERB_PAST_M": ["построил", "изучал", "организовал", "опубликовал", "разработал",
                    "исследовал", "открыл", "улучшил", "спроектировал", "восстановил",
                    "описал", "продемонстрировал"],
    "VERB_PAST_F": ["построила", "изучала", "организовала", "опубликовала", "разработала",
                    "исследовала", "открыла", "улучшила", "спроектировала", "восстановила",
                    "описала", "продемонстрировала"],
    "OBJ_ACC": ["новый проект", "книгу об истории", "исследование природы", "большой дом",
                "редкий вид растений", "местный рынок", "спорттивный клуб",
                "новый метод обучения", "выставку современного искусства",
                "систему общественного транспорта", "учебник по физике",
                "сад с редкими деревьями"],
    "PHRASE_NOM_PL": ["местные жители", "новые технологии", "редкие растения",
                      "исследователи", "студенты", "врачи", "инженеры", "туристы",
                      "фермеры", "школьники", "добровольцы", "художники"],
    "INST": ["интернетом", "новыми технологиями", "общественным транспортом",
             "электронными книгами", "открытыми данными", "современным оборудованием"],
    "QUALITY_FEM_INST": ["высокой эффективностью", "отличной организацией",
                         "удобной системой", "богатой историей", "развитой инфраструктурой"],
    "PREDICATE": ["значительно лучше", "более популярными", "важнее для общества",
                  "полезнее для здоровья", "доступнее для всех", "интереснее для молодёжи"],
    "NOUN_NOM_PL": ["редкие растения", "старые традиции", "местные продукты",
                    "новые материалы", "общественные услуги", "культурные события",
                    "дикие животные", "древние тексты"],
}

EN["NAME"] = EN["NAME_M"] + EN["NAME_F"]
EN["NAME2"] = EN["NAME"]
RU["NAME"] = RU["NAME_M"] + RU["NAME_F"]
RU["NAME2"] = RU["NAME"]

# --------------------------------------------------------------------------
#  Шаблоны. Синтаксические слоты согласованы внутри фраз (для RU — падежи,
#  род и число подобраны так, чтобы фразы оставались грамотными).
# --------------------------------------------------------------------------

EN_PROSE = [
    "{NAME} moved to {CITY} in {YEAR} to join {ORG}.",
    "The {ADJ} {NOUN} quickly became one of the most {ADJ2} places in {CITY}.",
    "According to {ORG}, {PCT} percent of local {NOUN_PL} now use {OBJECT} every day.",
    "Every {SEASON}, thousands of visitors come to {CITY} to see the {ADJ} {NOUN}.",
    "Scientists who study {FIELD} believe that {NOUN_PL} can become more {ADJ2} over time.",
    "{NAME} published a {ADJ} book about {FIELD} and received several awards.",
    "The team spent {NUM} months developing {OBJECT} for {ORG}.",
    "Local {NOUN_PL} in {CITY} are known for their {ADJ} quality and {ADJ2} design.",
    "In {YEAR}, the government announced a plan to support {FIELD} and small businesses.",
    "Many people think that the {NOUN} is {ADJ}, but researchers describe it as surprisingly {ADJ2}.",
    "The {ADJ} {NOUN} near {CITY} attracts {NUM} thousand visitors every {SEASON}.",
    "{NAME} and {NAME2} founded a small company that makes {OBJECT_PL}.",
    "During the annual {EVENT}, thousands of {NOUN_PL} gathered in the center of {CITY}.",
    "Experts recommend spending at least {NUM} minutes a day on {ACTIVITY}.",
    "The history of {CITY} is full of {ADJ} stories about {NOUN_PL} and {FIELD}.",
    "A recent study shows that {NOUN_PL} are becoming more {ADJ2} in {COUNTRY}.",
    "At {ORG}, specialists plan to open a new {ADJ} center for {FIELD} next {SEASON}.",
    "{NAME} started learning {FIELD} at the age of {NUM}.",
    "In the morning, the {ADJ} {NOUN} fills the streets of {CITY} with {ADJ2} light.",
    "The engineers replaced the old {OBJECT} with a more {ADJ2} one.",
    "It is well known that {NOUN_PL} play an important role in {FIELD}.",
    "In {COUNTRY}, people are proud of their {ADJ} {NOUN_PL} and {ADJ2} traditions.",
    "The price of {OBJECT} changed by {PCT} percent compared with last {SEASON}.",
    "{NAME} believes that the future of {FIELD} depends on {ADJ} {NOUN_PL}.",
    "Visitors can explore {NUM} exhibition halls and a {ADJ} garden at {ORG}.",
    "After {NUM} years of work, the {ADJ} {NOUN} was finally completed in {YEAR}.",
    "The {ADJ} course on {FIELD} helps students understand {NOUN_PL} better.",
    "Every morning {NAME} walks through {CITY} to the {ORG} where {NAME2} works.",
    "{NOUN_PL} and {NOUN_PL2} often compete for resources in the field of {FIELD}.",
    "The results were {ADJ}: {PCT} percent of {NOUN_PL} showed {ADJ2} improvement.",
    "Last {SEASON}, {NAME} visited {CITY} and wrote a long report about {FIELD}.",
    "The {ADJ} market for {OBJECT_PL} grew by {PCT} percent in {YEAR}.",
    "One of the most {ADJ2} features of the {NOUN} is its {ADJ} structure.",
    "Local schools now teach {FIELD} to children from the age of {NUM}.",
    "If you travel to {CITY}, do not miss the {ADJ} {NOUN} near {ORG}.",
]

RU_PROSE = [
    "{NAME_M} переехал {CITY_ACC} в {YEAR} году и начал работать в {ORG_PREP}.",
    "{NAME_F} переехала {CITY_ACC} в {YEAR} году и начала работать в {ORG_PREP}.",
    "В {YEAR} году {NAME_M} {VERB_PAST_M} {OBJ_ACC}.",
    "В {YEAR} году {NAME_F} {VERB_PAST_F} {OBJ_ACC}.",
    "Согласно отчёту, {PCT} процентов опрошенных каждый день пользуются {INST}.",
    "{SEASON_RU} тысячи туристов приезжают {CITY_ACC}, чтобы увидеть {OBJ_ACC}.",
    "Учёные, которые изучают {FIELD_ACC}, считают, что со временем {PHRASE_NOM_PL} станут {PREDICATE}.",
    "{NAME_M} опубликовал {OBJ_ACC} и получил несколько наград.",
    "{NAME_F} опубликовала {OBJ_ACC} и получила несколько наград.",
    "Команда провела {NUM} месяцев, разрабатывая {OBJ_ACC} для {ORG_GEN}.",
    "{CITY_PREP} {PHRASE_NOM_PL} известны своей {QUALITY_FEM_INST}.",
    "В {YEAR} году власти объявили план поддержки {FIELD_GEN} и малого бизнеса.",
    "Многие считают это простым делом, однако исследователи называют результат {PREDICATE}.",
    "{NAME_M} и {NAME2} основали небольшую компанию, которая создаёт {OBJ_ACC}.",
    "Во время ежегодного фестиваля в центре города собрались {PHRASE_NOM_PL}.",
    "Эксперты рекомендуют уделять не меньше {NUM} минут в день {ACTIVITY}.",
    "История города полна интересных событий, связанных {FIELD_INST}.",
    "Недавнее исследование показало, что {NOUN_NOM_PL} становятся {PREDICATE} {COUNTRY_PREP}.",
    "В {ORG_PREP} собираются открыть новый центр, где будут изучать {FIELD_ACC}.",
    "{NAME_M} начал изучать {FIELD_ACC} в возрасте {NUM} лет.",
    "{NAME_F} начала изучать {FIELD_ACC} в возрасте {NUM} лет.",
    "Утром на улицах города {PHRASE_NOM_PL} спешат по своим делам.",
    "Инженеры заменили старое оборудование на более современное.",
    "Хорошо известно, что {PHRASE_NOM_PL} играют важную роль в области {FIELD_GEN}.",
    "{COUNTRY_PREP} известны традиции, связанные {FIELD_INST}.",
    "Цена на оборудование изменилась на {PCT} процентов по сравнению с прошлым годом.",
    "{NAME_M} считает, что будущее {FIELD_GEN} зависит от новых исследований.",
    "{NAME_F} считает, что будущее {FIELD_GEN} зависит от новых исследований.",
    "Посетители могут осмотреть {NUM} выставочных залов и сад у {ORG_GEN}.",
    "После {NUM} лет работы проект был завершён в {YEAR} году.",
    "{SEASON_RU} {NAME_M} приехал {CITY_ACC} и написал подробный отчёт {FIELD_O}.",
    "{SEASON_RU} {NAME_F} приехала {CITY_ACC} и написала подробный отчёт {FIELD_O}.",
    "У местных школ теперь есть возможность преподавать {FIELD_ACC} с {NUM} лет.",
    "Если вы приедете {CITY_ACC}, обязательно посмотрите местные достопримечательности.",
]

EN_CONNECT = ["Moreover, ", "However, ", "In addition, ", "As a result, ", "Meanwhile, ",
              "For this reason, ", "At the same time, ", "Later that year, ",
              "According to the report, ", "Interestingly, ", ""]
RU_CONNECT = ["Кроме того, ", "Однако, ", "В то же время, ", "В результате, ",
              "По мнению экспертов, ", "Через несколько лет, ", "Как сообщают источники, ",
              "Интересно, что ", "Тем не менее, ", ""]

EN_QA = [
    {"fact": "{NAME} founded {ORG} in {CITY} in {YEAR}.",
     "q": "In which year did {NAME} found {ORG}?", "a": "In {YEAR}.", "slots": ["YEAR"]},
    {"fact": "{NAME} moved to {CITY} in {YEAR}.",
     "q": "Where did {NAME} move to in {YEAR}?", "a": "{CITY}.", "slots": ["CITY"]},
    {"fact": "The {ADJ} {NOUN} in {CITY} was built in {YEAR}.",
     "q": "When was the {ADJ} {NOUN} in {CITY} built?", "a": "In {YEAR}.", "slots": ["YEAR"]},
    {"fact": "{PCT} percent of {NOUN_PL} in {CITY} use {OBJECT}.",
     "q": "What percentage of {NOUN_PL} in {CITY} use {OBJECT}?", "a": "{PCT} percent.", "slots": ["PCT"]},
    {"fact": "{NAME} published a book about {FIELD} after {NUM} years of research.",
     "q": "How many years of research did {NAME} do before publishing the book?",
     "a": "{NUM} years.", "slots": ["NUM"]},
    {"fact": "The new center at {ORG} cost {NUM} million dollars.",
     "q": "How much did the new center cost?", "a": "{NUM} million dollars.", "slots": ["NUM"]},
    {"fact": "Every {SEASON} the {ADJ} {NOUN} attracts visitors to {CITY}.",
     "q": "What attracts visitors to {CITY} every {SEASON}?",
     "a": "The {ADJ} {NOUN}.", "slots": ["SEASON"]},
    {"fact": "{NAME} and {NAME2} created {OBJECT} for {ORG}.",
     "q": "Who created {OBJECT}?", "a": "{NAME} and {NAME2}.", "slots": ["NAME", "NAME2"]},
]

RU_QA = [
    {"fact": "{NAME_M} основал компанию {CITY_PREP} в {YEAR} году.",
     "q": "В каком году {NAME_M} основал компанию?", "a": "В {YEAR} году.", "slots": ["YEAR"]},
    {"fact": "{NAME_F} переехала {CITY_ACC} в {YEAR} году.",
     "q": "Куда переехала {NAME_F} в {YEAR} году?", "a": "{CITY_ACC}.", "slots": ["CITY_ACC"]},
    {"fact": "{NAME_M} {VERB_PAST_M} {OBJ_ACC} в {YEAR} году.",
     "q": "Когда это произошло?", "a": "В {YEAR} году.", "slots": ["YEAR"]},
    {"fact": "Исследование проводил {NAME_M} в течение {NUM} месяцев.",
     "q": "Сколько месяцев длилось исследование?", "a": "{NUM} месяцев.", "slots": ["NUM"]},
    {"fact": "{PCT} процентов опрошенных пользуются {INST}.",
     "q": "Сколько процентов опрошенных пользуются {INST}?",
     "a": "{PCT} процентов.", "slots": ["PCT"]},
    {"fact": "{NAME_F} опубликовала {OBJ_ACC} после {NUM} лет работы.",
     "q": "Сколько лет {NAME_F} работала над этим?", "a": "{NUM} лет.", "slots": ["NUM"]},
    {"fact": "В {YEAR} году в {CITY_PREP} открыли новый центр.",
     "q": "Где открыли новый центр в {YEAR} году?", "a": "{CITY_PREP}.", "slots": ["CITY_PREP"]},
    {"fact": "Эксперты рекомендуют уделять {NUM} минут в день {ACTIVITY}.",
     "q": "Сколько минут в день рекомендуют уделять этому?",
     "a": "{NUM} минут.", "slots": ["NUM"]},
]

EN_INSTRUCT = [
    ("Explain why {NOUN_PL} are important for {FIELD}.",
     ["{NOUN_PL} play a key role in {FIELD}.",
      "Without them, progress in {FIELD} would be much slower.",
      "That is why researchers pay so much attention to {NOUN_PL}."]),
    ("Give three practical tips about {ACTIVITY}.",
     ["First, start small and be consistent with {ACTIVITY}.",
      "Second, track your progress every week and adjust your plan.",
      "Third, do not be afraid to ask {NOUN_PL} for advice and support."]),
    ("What is the {NOUN} and why is it useful?",
     ["A {NOUN} is a {ADJ} example of modern development in {FIELD}.",
      "People appreciate its {ADJ2} design and thoughtful details.",
      "Today it can be found in {CITY} and many other cities."]),
    ("Write a short text about {CITY}.",
     ["{CITY} is one of the most {ADJ} cities in the world.",
      "It is known for its {NOUN_PL} and {ADJ2} traditions.",
      "Every {SEASON} thousands of visitors come to see its famous {NOUN}."]),
    ("Compare {NOUN} and {NOUN_PL2} in a few sentences.",
     ["A {NOUN} is usually more {ADJ}, while {NOUN_PL2} are more {ADJ2}.",
      "Both are widely used in {FIELD} and in everyday life.",
      "Experts say the choice depends on your goals and resources."]),
    ("Summarize the main idea of {FIELD} for a beginner.",
     ["{FIELD} studies how the world works and how people use that knowledge.",
      "Beginners should start with simple examples and clear definitions.",
      "With time, even complex topics in {FIELD} become easy to understand."]),
]

RU_INSTRUCT = [
    ("Объясни, почему {NOUN_NOM_PL} важны для общества.",
     ["{NOUN_NOM_PL} играют ключевую роль в нашей жизни.",
      "Без них развитие многих областей шло бы значительно медленнее.",
      "Именно поэтому исследователи уделяют им так много внимания."]),
    ("Дай три практических совета по теме «{FIELD_NOM}».",
     ["Начинайте с малого и занимайтесь регулярно.",
      "Следите за прогрессом каждую неделю и корректируйте план.",
      "Не бойтесь спрашивать совета у тех, кто уже достиг результата."]),
    ("Что такое {FIELD_NOM} и чем это полезно?",
     ["{FIELD_NOM} изучает, как устроен мир и как люди используют эти знания.",
      "Начинать лучше с простых примеров и понятных определений.",
      "Со временем даже сложные темы становятся понятными каждому."]),
    ("Напиши короткий текст о городе.",
     ["Каждый город имеет свою богатую историю и уникальные традиции.",
      "Местные жители известны своей {QUALITY_FEM_INST}.",
      "{SEASON_RU} сюда приезжают тысячи туристов со всей страны."]),
    ("Сравни старые и новые технологии.",
     ["Старые технологии были простыми и надёжными, новые — более {PREDICATE}.",
      "Оба подхода используются в разных областях до сих пор.",
      "Выбор зависит от ваших целей и доступных ресурсов."]),
    ("Составь краткий план изучения новой темы.",
     ["Сначала определите цель и соберите базовые материалы.",
      "Затем занимайтесь регулярно, уделяя хотя бы {NUM} минут в день.",
      "В конце закрепите результат на практике и поделитесь опытом с другими."]),
]

EN_DIALOG = [
    ["Hi {NAME}! How is your project about the {NOUN} going?",
     "It is going well, thanks! We finished the {ADJ} part last week.",
     "Great! Are you planning to present it in {CITY}?",
     "Yes, next {SEASON}. The {NOUN_PL} from {ORG} will join us."],
    ["Did you hear about the new {EVENT} in {CITY}?",
     "Yes! I heard {NAME} is organizing it with {ORG}.",
     "Are you going to participate?",
     "Of course. I have been preparing for {NUM} weeks already."],
    ["What are your plans for this {SEASON}?",
     "I want to visit {CITY} and learn more about {FIELD}.",
     "That sounds interesting. Is it your first time there?",
     "No, I visited it in {YEAR}, but this time I will stay longer."],
    ["I am thinking about starting {ACTIVITY}.",
     "That is a great idea! {NOUN_PL} say it really helps.",
     "Do you have any tips for beginners?",
     "Start with {NUM} minutes a day and do not give up too early."],
]

RU_DIALOG = [
    ["Привет, {NAME}! Как продвигается твой проект?",
     "Всё хорошо, спасибо! На прошлой неделе мы закончили важный этап.",
     "Отлично! Вы планируете показать результат {SEASON_RU}?",
     "Да, к нам присоединятся коллеги из {ORG_GEN}."],
    ["Слышал, {CITY_PREP} готовится большой праздник?",
     "Да, его организует {NAME2} вместе с местными жителями.",
     "Ты тоже будешь участвовать?",
     "Конечно, я готовлюсь уже несколько недель."],
    ["Какие у тебя планы на этот год?",
     "Хочу изучать {FIELD_ACC} и больше времени уделять {ACTIVITY}.",
     "Звучит интересно. С чего начнёшь?",
     "С простых материалов, а потом перейду к сложным темам."],
    ["Я думаю начать заниматься чем-то новым.",
     "Это отличная идея! Главное — не бросать после первых трудностей.",
     "А с чего лучше начать?",
     "Уделяй хотя бы {NUM} минут в день и постепенно увеличивай нагрузку."],
]

# --------------------------------------------------------------------------
#  Генерация записей
# --------------------------------------------------------------------------

TITLE_EN = ["A New Look at {FIELD}", "{NOUN_PL}: Facts and Stories", "Life in {CITY}",
            "Modern {FIELD}: an Overview", "Why {NOUN_PL} Matter", "{SEASON} Notes on {FIELD}",
            "People and {NOUN_PL} in {CITY}"]
TITLE_RU = ["Новый взгляд на {FIELD_ACC}", "{FIELD_NOM}: факты и истории", "Жизнь в большом городе",
            "Современная {FIELD_NOM}: обзор", "Заметки {FIELD_O}", "Люди и традиции",
            "Что важно знать {FIELD_O}"]


def _pools(lang):
    return EN if lang == "en" else RU


def _fill(tmpl, rng, pools, slot_names):
    return tmpl.format(**{s: rng.choice(pools[s]) for s in slot_names})


def _prepare(templates):
    out = []
    for t in templates:
        out.append((t, tuple(sorted(set(SLOT_RE.findall(t))))))
    return out


EN_PROSE_P = _prepare(EN_PROSE)
RU_PROSE_P = _prepare(RU_PROSE)
EN_CONNECT_P = _prepare(EN_CONNECT)
RU_CONNECT_P = _prepare(RU_CONNECT)

PROPER = set(EN["NAME_M"] + EN["NAME_F"] + EN["CITY"]) | set(RU["NAME_M"] + RU["NAME_F"])


def _make_title(rng, pools, title_list):
    t = rng.choice(title_list)
    return t.format(**{s: rng.choice(pools[s]) for s in SLOT_RE.findall(t)})


def _add_connective(conn, s):
    """Стыкует вводное слово с предложением, не ломая заглавные буквы имён."""
    if not conn:
        return s
    first = s.split(" ", 1)[0]
    if first not in PROPER:
        s = first.lower() + s[len(first):]
    return conn + s


def _cap(s):
    return s[0].upper() + s[1:] if s else s


def _qa_record(qa_tmpl, rng, pools):
    slots = tuple(sorted(set(SLOT_RE.findall(qa_tmpl["fact"] + qa_tmpl["q"] + qa_tmpl["a"]))))
    vals = {s: rng.choice(pools[s]) for s in slots}
    fact = qa_tmpl["fact"].format(**vals)
    q = qa_tmpl["q"].format(**vals)
    a = qa_tmpl["a"].format(**vals)
    if a and a[0].isalpha() and a[0].islower():
        a = a[0].upper() + a[1:]
    return q, a, fact


def gen_record(rng, lang, rtype):
    rec = _gen_record_raw(rng, lang, rtype)
    for k, v in rec.items():
        if isinstance(v, str) and k not in ("type", "source", "license", "lang"):
            v = _cap(v)
            if lang == "en":
                v = A_AN_RE.sub(lambda m: ("An" if m.group(1) == "A" else "an") + " " + m.group(2), v)
            rec[k] = v
        elif k == "turns" and isinstance(v, list):
            rec[k] = [_cap(t) for t in v]
    return rec


def _gen_record_raw(rng, lang, rtype):
    """Возвращает dict-запись корпуса (без id)."""
    pools = _pools(lang)
    if rtype == "prose":
        if lang == "en":
            n_par = rng.randint(3, 6)
            title = _make_title(rng, pools, TITLE_EN)
            parts = []
            for _ in range(n_par):
                sents = []
                for j in range(rng.randint(4, 7)):
                    t, slots = rng.choice(EN_PROSE_P)
                    s = _cap(_fill(t, rng, pools, slots))
                    if j == 0 and rng.random() < 0.5:
                        c_t, c_slots = rng.choice(EN_CONNECT_P)
                        s = _add_connective(_fill(c_t, rng, pools, c_slots), s)
                    sents.append(s)
                parts.append(" ".join(sents))
            text = "\n\n".join(parts)
        else:
            n_par = rng.randint(3, 6)
            title = _make_title(rng, pools, TITLE_RU)
            parts = []
            for _ in range(n_par):
                sents = []
                for j in range(rng.randint(4, 7)):
                    t, slots = rng.choice(RU_PROSE_P)
                    s = _cap(_fill(t, rng, pools, slots))
                    if j == 0 and rng.random() < 0.5:
                        c_t, c_slots = rng.choice(RU_CONNECT_P)
                        s = _add_connective(_fill(c_t, rng, pools, c_slots), s)
                    sents.append(s)
                parts.append(" ".join(sents))
            text = "\n\n".join(parts)
        return {"lang": lang, "type": "prose", "source": "synthetic",
                "license": "CC0-1.0", "title": title, "text": text}

    if rtype == "qa":
        qa_tmpls = EN_QA if lang == "en" else RU_QA
        q, a, context = _qa_record(rng.choice(qa_tmpls), rng, pools)
        text = (f"Context: {context}\n\nQuestion: {q}\nAnswer: {a}" if lang == "en"
                else f"Контекст: {context}\n\nВопрос: {q}\nОтвет: {a}")
        return {"lang": lang, "type": "qa", "source": "synthetic",
                "license": "CC0-1.0", "question": q, "answer": a,
                "context": context, "text": text}

    if rtype == "dialog":
        turns_tmpl = rng.choice(EN_DIALOG if lang == "en" else RU_DIALOG)
        turns = []
        for t in turns_tmpl:
            slots = tuple(sorted(set(SLOT_RE.findall(t))))
            turns.append(_cap(_fill(t, rng, pools, slots)))
        sep = "\n" if lang == "en" else "\n"
        text = sep.join(turns)
        return {"lang": lang, "type": "dialog", "source": "synthetic",
                "license": "CC0-1.0", "turns": turns, "text": text}

    # instruct
    instr, outs = rng.choice(EN_INSTRUCT if lang == "en" else RU_INSTRUCT)
    slots = tuple(sorted(set(SLOT_RE.findall(instr + "".join(outs)))))
    vals = {s: rng.choice(pools[s]) for s in slots}
    instruction = instr.format(**vals)
    output = " ".join(o.format(**vals) for o in outs)
    if lang == "en":
        text = f"### Instruction:\n{instruction}\n\n### Response:\n{output}"
    else:
        text = f"### Инструкция:\n{instruction}\n\n### Ответ:\n{output}"
    return {"lang": lang, "type": "instruct", "source": "synthetic",
            "license": "CC0-1.0", "instruction": instruction,
            "input": "", "output": output, "text": text}


TYPE_WEIGHTS = {"prose": 0.55, "qa": 0.15, "dialog": 0.12, "instruct": 0.18}


def iter_words(target_words, lang, types, rng):
    """Генерирует записи, пока не наберётся ~target_words слов."""
    weights = [TYPE_WEIGHTS[t] for t in types]
    total = sum(weights)
    weights = [w / total for w in weights]
    done = 0
    while done < target_words:
        rtype = rng.choices(types, weights=weights, k=1)[0]
        rec = gen_record(rng, lang, rtype)
        done += len(rec["text"].split())
        yield rec, done


def write_corpus(out_base, fmt, lang, target_words, types, seed, stats):
    """Пишет корпус в <out_base>.<fmt>[.gz], попутно собирая статистику."""
    rng = random.Random(seed)
    path = f"{out_base}.{fmt}"
    opener = gzip.open if path.endswith(".gz") else open
    mode = "wt"
    n_rec = n_words = n_chars = 0
    t0 = time.time()
    with opener(path, mode, encoding="utf-8") as fh:
        for rec, done in iter_words(target_words, lang, types, rng):
            rec["id"] = f"{lang}-synthetic-{n_rec:08d}"
            if fmt == "jsonl":
                fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
            else:
                fh.write(rec["text"] + "\n\n")
            n_rec += 1
            n_words = done
            n_chars += len(rec["text"])
            if n_rec % 20000 == 0:
                rate = done / max(time.time() - t0, 1e-9)
                print(f"  [{lang}] {done:,} слов ({rate:,.0f} слов/с)...", file=sys.stderr)
    stats[lang] = {"source": "synthetic", "records": n_rec, "words": n_words,
                   "chars": n_chars, "file": path}
    print(f"  [{lang}] готово: {n_rec:,} записей, {n_words:,} слов → {path}", file=sys.stderr)


def main():
    ap = argparse.ArgumentParser(description="Synthetic EN/RU corpus generator")
    ap.add_argument("--words", type=int, default=1_000_000,
                    help="целевое число слов (при --lang both делится пополам)")
    ap.add_argument("--lang", choices=["en", "ru", "both"], default="both")
    ap.add_argument("--types", default="prose,qa,dialog,instruct",
                    help="через запятую: prose,qa,dialog,instruct")
    ap.add_argument("--format", choices=["jsonl", "txt"], default="jsonl")
    ap.add_argument("--out", default="synthetic", help="префикс выходных файлов")
    ap.add_argument("--seed", type=int, default=42)
    ap.add_argument("--gz", action="store_true", help="сжать вывод (gzip)")
    args = ap.parse_args()

    types = [t.strip() for t in args.types.split(",") if t.strip()]
    unknown = set(types) - set(TYPE_WEIGHTS)
    if unknown:
        ap.error(f"неизвестные типы: {unknown}")

    langs = ["en", "ru"] if args.lang == "both" else [args.lang]
    per_lang = args.words // len(langs)
    fmt = args.format + (".gz" if args.gz or args.out.endswith(".gz") else "")

    stats = {}
    for i, lang in enumerate(langs):
        base = args.out if len(langs) == 1 else f"{args.out}_{lang}"
        write_corpus(base, fmt, lang, per_lang, types, args.seed + i * 1000, stats)

    stats_path = f"{args.out}.stats.json"
    with open(stats_path, "w", encoding="utf-8") as fh:
        json.dump(stats, fh, ensure_ascii=False, indent=2)
    print(f"Статистика: {stats_path}", file=sys.stderr)


if __name__ == "__main__":
    main()
